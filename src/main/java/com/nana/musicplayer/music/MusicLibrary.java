package com.nana.musicplayer.music;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.nana.musicplayer.NanaMusicPlayer;

import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 在数据源、本地缓存和音频播放器之间做协调。
 *
 * <p>UI 只应依赖本类；替换 {@link MusicSource} 的具体实现（目前是直接访问 QQ 音乐接口的
 * {@link HttpMusicSource}）不会影响调用方。</p>
 *
 * <p>歌单、歌曲列表同时缓存于内存和磁盘（{@code nanamusicplayer/cache/meta/}），
 * 因此重新打开游戏时可以立即显示内容，同时后台刷新保持其更新。</p>
 */
public final class MusicLibrary {
    private static final Gson GSON = new Gson();
    private static final Pattern HTTP_STATUS = Pattern.compile("HTTP\\s+(\\d{3})");
    private static final Type PLAYLIST_LIST = new TypeToken<List<PlaylistInfo>>() {
    }.getType();
    private static final Type SONG_LIST = new TypeToken<List<SongInfo>>() {
    }.getType();

    private static MusicLibrary instance;

    /** 按需创建的共享实例；首次调用时创建，默认数据源为 {@link HttpMusicSource}。 */
    public static MusicLibrary get() {
        if (instance == null) {
            instance = new MusicLibrary(new HttpMusicSource());
        }
        return instance;
    }

    private final MusicSource source;
    private final AudioPlayer player = new AudioPlayer();
    /** 最近一次开始播放的曲目 URL（用于向房间广播）。 */
    private volatile String lastAudioUrl;
    /** 该 URL 属于哪个播放请求；快速切歌时防止旧请求的 URL 覆盖/冒充当前歌曲。 */
    private volatile long lastAudioUrlRequestId = -1L;
    private final Object audioUrlLock = new Object();
    private final PlaybackController controller;
    /** 每次新的播放请求或取消都会递增；异步下载/远端播放回调只有最后一次仍生效。 */
    private final java.util.concurrent.atomic.AtomicLong playRequestId =
            new java.util.concurrent.atomic.AtomicLong();

    /** 会话缓存：歌单列表只在需要时拉取并按 TTL 后台刷新，歌曲列表则按歌单各缓存一个 future。 */
    private volatile CompletableFuture<List<PlaylistInfo>> playlistsFuture;
    private final java.util.Map<String, CompletableFuture<List<SongInfo>>> songsFutures =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 本地增删歌曲后的歌单数量，防止已经发出的旧刷新请求把显示数量改回去。 */
    private final java.util.Map<String, Integer> localPlaylistCounts =
            new java.util.concurrent.ConcurrentHashMap<>();

    public MusicLibrary(MusicSource source) {
        this.source = source;
        this.controller = new PlaybackController(this);
        player.setOnFinished(() -> controller.onTrackFinished());
        // 恢复上次保存的音量；音量滑块之后只改播放器和配置，不会另存一份状态。
        player.setVolume(com.nana.musicplayer.config.MusicPlayerConfig.volume());
        MusicCache.ensureDirs();
    }

    public MusicSource source() {
        return source;
    }

    public AudioPlayer player() {
        return player;
    }

    /** 取消仍在下载中的旧播放请求；当前正在播放的音频不受影响，由调用方决定是否 stop。 */
    public void cancelPendingPlayback() {
        long cancelledId = playRequestId.incrementAndGet();
        var callback = onPlaybackCancelled;
        if (callback != null) {
            callback.accept(cancelledId);
        }
    }

    private void notifySongLoading(long requestId, SongInfo song) {
        var callback = onSongLoading;
        if (callback != null) {
            callback.accept(requestId, song);
        }
    }

    private void notifySongReady(long requestId, SongInfo song) {
        var callback = onSongReady;
        if (callback != null) {
            callback.accept(requestId, song);
        }
    }

    private void notifySongFailed(long requestId, SongInfo song, String reason) {
        var callback = onSongFailed;
        if (callback != null) {
            callback.accept(new SongFailure(requestId, song, reason, true));
        }
    }

    /** 只通知 UI 收尾（清加载态），不写入“播放失败”消息；VIP 拦截使用。 */
    private void notifySongBlockedQuietly(long requestId, SongInfo song, String reason) {
        var callback = onSongFailed;
        if (callback != null) {
            callback.accept(new SongFailure(requestId, song, reason, false));
        }
    }

    /** 最近一次开始播放的曲目 URL；未知或请求代次已过期时返回 null。 */
    public String lastAudioUrl() {
        synchronized (audioUrlLock) {
            return lastAudioUrlRequestId == playRequestId.get() ? lastAudioUrl : null;
        }
    }

    private void rememberAudioUrl(long requestId, String url) {
        synchronized (audioUrlLock) {
            if (requestId != playRequestId.get()) {
                return;
            }
            lastAudioUrl = url;
            lastAudioUrlRequestId = requestId;
        }
    }

    /** 重新获取歌曲的 URL（缓存播放时手头没有可用的 URL）。 */
    public java.util.concurrent.CompletableFuture<String> fetchUrlFor(SongInfo song) {
        return source.fetchSongUrl(song.mid());
    }

    public PlaybackController controller() {
        return controller;
    }

    /**
     * 限制同时进行的可播放性探测数量。较长的搜索结果列表会为每一行发起一次探测
     * （每次最多请求三个音质的 URL），过去会把直连接口打满，并在渲染线程堆积数百个
     * 回调，导致游戏明显卡顿。
     */
    private static final java.util.concurrent.Semaphore PROBE_PERMITS =
            new java.util.concurrent.Semaphore(4);
    private static final java.util.concurrent.ExecutorService PROBE_QUEUE =
            java.util.concurrent.Executors.newFixedThreadPool(4, runnable -> {
                Thread thread = new Thread(runnable, "NanaMusic-Probe");
                thread.setDaemon(true);
                return thread;
            });

    /** 在后台线程上等待空闲许可后执行一次探测（绝不在调用线程上等待）。 */
    private CompletableFuture<Boolean> probeLimited(String mid, String type) {
        return CompletableFuture.supplyAsync(() -> {
            PROBE_PERMITS.acquireUninterruptibly();
            return Boolean.TRUE;
        }, PROBE_QUEUE).thenCompose(ignored ->
                source.probePlayable(mid, type)
                        .whenComplete((result, error) -> PROBE_PERMITS.release()));
    }

    /** 检查歌曲是否有可播放的 URL（缓存结果分为可播放、不可播放和检查出错三种状态）。 */
    public CompletableFuture<Boolean> checkPlayable(String mid) {
        Boolean cached = PlayableCache.get(mid);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        if (PlayableCache.isChecked(mid)) {
            // 之前检查出错（网络/限流）。这里报告“未知”而不是“不可播放”：
            // 调用方不能因为一次临时错误就把歌曲置灰。
            return CompletableFuture.failedFuture(
                    new IllegalStateException("playability check previously errored"));
        }
        // 依次尝试 128、320、flac：部分歌曲只提供其中一种音质。
        return probeLimited(mid, "128")
                .thenCompose(first -> first
                        ? CompletableFuture.completedFuture(Boolean.TRUE)
                        : probeLimited(mid, "320"))
                .thenCompose(second -> second
                        ? CompletableFuture.completedFuture(Boolean.TRUE)
                        : probeLimited(mid, "flac"))
                .thenApply(ok -> {
                    PlayableCache.put(mid, ok);
                    return ok;
                })
                .exceptionallyCompose(error -> {
                    // 探测本身失败（传输错误/限流）：将其记为“出错”，避免歌曲被当成不可播放，
                    // 并把失败向上传播，让调用方跳过置灰分支。
                    PlayableCache.putError(mid);
                    return CompletableFuture.failedFuture(error);
                });
    }

    /**
     * 播放失败通知：包含请求代次，UI 只在它仍是最新请求时清理加载状态。
     * {@code showMessage} 为 false 时只做状态收尾，不写入消息列表（目前用于 VIP 拦截）。
     */
    public record SongFailure(long requestId, SongInfo song, String reason, boolean showMessage) {
    }

    /** 歌曲开始下载时通知（播放器栏显示“加载中”）。 */
    private volatile java.util.function.BiConsumer<Long, SongInfo> onSongLoading;

    public void setOnSongLoading(java.util.function.BiConsumer<Long, SongInfo> callback) {
        this.onSongLoading = callback;
    }

    /** 歌曲下载完成且已开始播放时通知。 */
    private volatile java.util.function.BiConsumer<Long, SongInfo> onSongReady;

    public void setOnSongReady(java.util.function.BiConsumer<Long, SongInfo> callback) {
        this.onSongReady = callback;
    }

    /** 歌曲永久失败时通知（VIP/无版权/下载或播放器失败）。 */
    private volatile java.util.function.Consumer<SongFailure> onSongFailed;

    public void setOnSongFailed(java.util.function.Consumer<SongFailure> callback) {
        this.onSongFailed = callback;
    }

    /** 播放请求被取消且没有新请求接替时的通知（用于清理加载状态）。 */
    private volatile java.util.function.Consumer<Long> onPlaybackCancelled;

    public void setOnPlaybackCancelled(java.util.function.Consumer<Long> callback) {
        this.onPlaybackCancelled = callback;
    }

    /** 供客户端 UI 在异步回调真正执行前检查该请求是否已被更新的播放替换。 */
    public boolean isCurrentPlayRequest(long requestId) {
        return requestId == playRequestId.get();
    }

    /** 歌曲是否有任意音质已经下载到本地。 */
    public boolean isCached(String mid) {
        return bestCachedFile(mid) != null;
    }

    /** 返回歌曲已缓存的最高音质文件；没有缓存时返回 null。 */
    private static Path bestCachedFile(String mid) {
        for (String type : new String[]{"flac", "320", "128"}) {
            String extension = "flac".equals(type) ? "flac" : "mp3";
            Path file = MusicCache.songFile(mid + "_" + type, extension);
            if (java.nio.file.Files.isRegularFile(file)) {
                return file;
            }
        }
        return null;
    }

    /** 播放指定歌曲（优先本地缓存，否则按配置音质逐级回退）。 */
    public void playSongInternal(SongInfo song) {
        if (song == null) {
            return;
        }
        long requestId = playRequestId.incrementAndGet();
        // 没有 VIP 权限不能播放 VIP 歌曲，即使本地有缓存也不行。
        // 这里覆盖常规播放路径（行点击、上一首/下一首、模式切换等）；房间同步走 playRemote。
        if (song.vipOnly() && !loggedIn) {
            notifySongBlockedQuietly(requestId, song, "当前账号没有 VIP 权限");
            return;
        }
        List<String> levels = qualityLevels();
        String wanted = levels.get(0);
        Path cached = bestCachedFile(song.mid());
        // 仅当缓存副本的音质不低于当前配置音质时才复用它；否则先获取更高音质，
        // 并把缓存文件保留为回退——这样切换 RQ/HQ/SQ 才会真正改变下载内容。
        if (cached != null && qualityRank(cachedQuality(cached)) >= qualityRank(wanted)) {
            if (startPlaybackFile(cached, song, requestId, null, 0L)) {
                NanaMusicPlayer.LOGGER.info("[music] now playing from cache: {} ({})",
                        song.title(), cachedQuality(cached));
            }
            return;
        }
        // 所有下载路径（行点击、上一首/下一首、模式切换）都从这里开始，
        // 所以播放器栏能对所有路径显示“加载中”。
        notifySongLoading(requestId, song);
        try {
            PlaybackDiagnostics.record("play", song.mid(), "start", song.title());
        } catch (RuntimeException error) {
            NanaMusicPlayer.LOGGER.warn("[music] diagnostics failed for {}", song.title(), error);
        }
        // 始终从配置的音质开始。（QualityCache 过去会用来设定起始索引，
        // 导致一首曾在 128k 播放过的歌被永久固定在 128k，即使之后切到 HQ/SQ 也是如此。）
        try {
            tryPlayLevel(song, levels, 0, cached, 1, requestId, null);
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to start download for {}", song.title(), error);
            notifySongFailed(requestId, song, playbackFailureReason(error, song));
        }
    }

    /**
     * 文件准备完成后真正启动音频线程并通知 UI。成功路径在这里统一收口，
     * 即使歌词、最近播放或缓存清理出错，也不会阻断 onSongReady 而让界面永久停在“加载中”。
     */
    private boolean startPlaybackFile(Path path, SongInfo song, long requestId, String quality,
                                      long remotePositionMs) {
        if (requestId != playRequestId.get()) {
            return false;
        }
        if (path == null || !java.nio.file.Files.isRegularFile(path)) {
            notifySongFailed(requestId, song, "音频文件不可用（下载未完成或缓存文件已丢失）");
            return false;
        }
        // 下载线程和用户点击线程并发：启动音频线程前最后再确认一次请求代次，
        // 避免旧请求在等待磁盘/文件检查后反过来启动并覆盖刚点的新歌。
        if (requestId != playRequestId.get()) {
            return false;
        }
        try {
            boolean started = player.play(path, song.durationSeconds(), error -> {
                if (requestId == playRequestId.get()) {
                    notifySongFailed(requestId, song, audioFailureReason(error));
                }
            });
            if (!started) {
                return false;
            }
            if (remotePositionMs > 0L) {
                player.seek(remotePositionMs / 1000f);
            }
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to start audio for {}", song.title(), error);
            notifySongFailed(requestId, song, "系统错误：" + causeSummary(error));
            return false;
        }
        try {
            controller.onPlaySuccess();
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[music] play-success callback failed for {}",
                    song.title(), error);
        }
        notifySongReady(requestId, song);
        if (quality != null) {
            try {
                PlaybackDiagnostics.record("quality", song.mid(), "ok", quality);
                QualityCache.put(song.mid(), quality);
                NanaMusicPlayer.LOGGER.info("[music] now playing: {} ({})", song.title(), quality);
            } catch (Throwable error) {
                NanaMusicPlayer.LOGGER.warn("[music] quality bookkeeping failed for {}",
                        song.title(), error);
            }
        }
        try {
            LyricManager.load(song);
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[music] lyric load failed for {}", song.title(), error);
        }
        try {
            RecentSongs.add(song);   // 只有真正成功播放的歌曲才会进入“最近播放”。
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[music] recent update failed for {}", song.title(), error);
        }
        try {
            CacheManager.onPlayed(song.mid());
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[music] cache housekeeping failed for {}",
                    song.title(), error);
        }
        return true;
    }

    /** 按配置生成的音质回退链：flac → 320 → 128（实际起点取决于配置）。 */
    private static List<String> qualityLevels() {
        return switch (com.nana.musicplayer.config.MusicPlayerConfig.qualityStreamType()) {
            case "flac" -> List.of("flac", "320", "128");
            case "320" -> List.of("320", "128");
            default -> List.of("128");
        };
    }

    /** 0 = 128k，1 = 320k，2 = 无损；用于比较缓存文件与当前配置。 */
    private static int qualityRank(String type) {
        return switch (type) {
            case "flac" -> 2;
            case "320" -> 1;
            default -> 0;
        };
    }

    /** 从缓存文件名（{@code <mid>_<type>.<ext>}）中解析音质等级。 */
    private static String cachedQuality(Path file) {
        String name = file.getFileName().toString();
        if (name.endsWith("_flac.flac")) {
            return "flac";
        }
        if (name.endsWith("_320.mp3")) {
            return "320";
        }
        return "128";
    }

    /**
     * 尝试一个音质档位，失败则回退到下一个档位。每个异步完成回调都会检查
     * {@code requestId}，确保用户已经切到别的歌后，先前选择的歌曲不会再启动。
     */
    private void tryPlayLevel(SongInfo song, List<String> levels, int index, Path fallback,
                              int retries, long requestId, Throwable lastFailure) {
        if (requestId != playRequestId.get()) {
            return;
        }
        if (index >= levels.size()) {
            if (fallback != null) {
                // 没有更好的副本：播放磁盘上已有的文件。
                if (startPlaybackFile(fallback, song, requestId, null, 0L)) {
                    NanaMusicPlayer.LOGGER.info("[music] now playing from cache fallback: {} ({})",
                            song.title(), cachedQuality(fallback));
                }
                return;
            }
            String reason = playbackFailureReason(lastFailure, song);
            NanaMusicPlayer.LOGGER.warn("[music] no playable quality for {} ({}): {}",
                    song.title(), song.mid(), reason);
            notifySongFailed(requestId, song, reason);
            if (controller.isAutoAdvance()) {
                // 自动续播：跳过无法播放的曲目，避免卡住。
                controller.onPlayFailed();
            }
            return;
        }
        String type = levels.get(index);
        String extension = "flac".equals(type) ? "flac" : "mp3";
        String cacheName = song.mid() + "_" + type;
        source.fetchSongUrl(song.mid(), type)
                .thenCompose(url -> {
                    if (requestId != playRequestId.get()) {
                        return CompletableFuture.completedFuture(null);
                    }
                    if (url == null || url.isBlank()) {
                        return CompletableFuture.failedFuture(
                                new RuntimeException("empty audio url for " + song.mid()));
                    }
                    rememberAudioUrl(requestId, url);
                    return AudioDownloader.downloadIfMissing(url, MusicCache.songFile(cacheName, extension));
                })
                .whenComplete((path, error) -> {
                    if (requestId != playRequestId.get()) {
                        return;
                    }
                    try {
                        if (error != null) {
                            String message = String.valueOf(error.getMessage());
                            boolean downloadFailure = message.startsWith("Failed to download")
                                    || message.contains("java.lang.RuntimeException");
                            if (downloadFailure && retries > 0) {
                                // 重新请求 URL：接口可能返回不同的 CDN 节点。
                                NanaMusicPlayer.LOGGER.info(
                                        "[music] download failed, re-fetching url for {} ({} retry left)",
                                        song.mid(), retries);
                                PlaybackDiagnostics.record("quality", song.mid(), "retry",
                                        type + ": " + message);
                                tryPlayLevel(song, levels, index, fallback, retries - 1, requestId, error);
                                return;
                            }
                            NanaMusicPlayer.LOGGER.info("[music] quality {} unavailable for {}, trying lower",
                                    type, song.mid());
                            PlaybackDiagnostics.record("quality", song.mid(), "fail",
                                    type + ": " + message);
                            tryPlayLevel(song, levels, index + 1, fallback, retries, requestId, error);
                            return;
                        }
                        if (path == null) {
                            PlaybackDiagnostics.record("quality", song.mid(), "fail", type + ": empty path");
                            tryPlayLevel(song, levels, index + 1, fallback, retries, requestId, lastFailure);
                            return;
                        }
                        startPlaybackFile(path, song, requestId, type, 0L);
                    } catch (Throwable unexpected) {
                        NanaMusicPlayer.LOGGER.warn("[music] playback chain error for {}",
                                song.title(), unexpected);
                        notifySongFailed(requestId, song, playbackFailureReason(unexpected, song));
                    }
                });
    }

    /**
     * 把播放链路异常转换成用户可读的失败原因。
     * 优先识别音乐接口业务码，再识别 HTTP 状态、网络连接和本地系统异常。
     */
    private String playbackFailureReason(Throwable failure, SongInfo song) {
        if (failure == null) {
            return "没有可用的音频源";
        }
        HttpMusicSource.ApiException api = findCause(failure, HttpMusicSource.ApiException.class);
        if (api != null) {
            return apiFailureReason(api, song);
        }
        String messages = errorMessages(failure);
        String status = httpStatus(messages);
        if (status != null) {
            return httpFailureReason(status);
        }
        if (findCause(failure, java.net.http.HttpTimeoutException.class) != null) {
            return "连接音乐服务器超时，请检查网络后重试";
        }
        if (findCause(failure, java.net.UnknownHostException.class) != null) {
            return "无法解析音乐服务器地址，请检查网络或代理设置";
        }
        if (findCause(failure, java.net.ConnectException.class) != null
                || findCause(failure, java.net.NoRouteToHostException.class) != null) {
            return "无法连接音乐服务器，请检查网络";
        }
        if (findCause(failure, javax.net.ssl.SSLException.class) != null) {
            return "无法与音乐服务器建立安全连接";
        }
        if (findCause(failure, java.io.IOException.class) != null) {
            return "网络连接异常，请检查网络后重试";
        }
        if (messages.contains("empty audio url") || messages.contains("empty path")) {
            return "没有获取到可用的音频地址";
        }
        if (messages.contains("not playable")) {
            return "没有可用的音频源（可能无版权、需要会员或该音质不可用）";
        }
        if (messages.contains("Failed to download")) {
            return "音频下载失败，请稍后重试";
        }
        return "系统错误：" + causeSummary(failure);
    }

    /** 音乐接口业务码对应的具体原因。 */
    private String apiFailureReason(HttpMusicSource.ApiException api, SongInfo song) {
        int code = api.code();
        if (code == 104003) {
            if (!loggedIn) {
                return "未登录或登录已失效，无法播放需要权限的歌曲（错误码 104003）";
            }
            if (song != null && song.vipOnly()) {
                return "登录已失效，或当前账号没有 VIP/绿钻播放权限（错误码 104003）";
            }
            return "登录已失效，或当前账号没有该歌曲的播放权限（错误码 104003）";
        }
        if (code == 104004) {
            return "获取播放密钥失败，请稍后重试（错误码 104004）";
        }
        if (code == 104013) {
            return "当前播放设备受限（错误码 104013）";
        }
        if (api.getMessage() != null && api.getMessage().contains("not playable")) {
            return "没有可用的音频源（可能无版权、需要会员或该音质不可用）";
        }
        return "音乐接口返回错误（错误码 " + code + "）";
    }

    /** 音频线程/解码器错误对应的具体原因。 */
    private static String audioFailureReason(Throwable failure) {
        if (failure == null) {
            return "系统音频播放错误";
        }
        if (findCause(failure, javax.sound.sampled.LineUnavailableException.class) != null) {
            return "系统音频设备不可用（可能被其他程序占用或没有输出设备）";
        }
        if (findCause(failure, javax.sound.sampled.UnsupportedAudioFileException.class) != null) {
            return "音频文件损坏或格式不受支持";
        }
        if (findCause(failure, java.io.IOException.class) != null) {
            return "音频文件读取失败或文件已损坏";
        }
        return "系统音频播放错误：" + causeSummary(failure);
    }

    /** HTTP 状态码对应的原因。 */
    private static String httpFailureReason(String status) {
        int code;
        try {
            code = Integer.parseInt(status);
        } catch (NumberFormatException ignored) {
            return "音乐服务请求失败（HTTP " + status + "）";
        }
        if (code == 401 || code == 403) {
            return "登录已失效，或没有访问音乐服务的权限（HTTP " + code + "）";
        }
        if (code == 404) {
            return "请求的音频地址不存在（HTTP 404）";
        }
        if (code == 429) {
            return "请求过于频繁，请稍后重试（HTTP 429）";
        }
        if (code >= 500) {
            return "音乐服务暂时异常（HTTP " + code + "）";
        }
        return "音乐服务请求失败（HTTP " + code + "）";
    }

    private static String httpStatus(String messages) {
        if (messages == null) {
            return null;
        }
        Matcher matcher = HTTP_STATUS.matcher(messages);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** 按原因链顺序查找指定类型的异常，用于剥掉 CompletionException 等包装。 */
    private static <T extends Throwable> T findCause(Throwable failure, Class<T> type) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        return null;
    }

    private static String errorMessages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (current.getMessage() != null) {
                messages.append(current.getMessage()).append(' ');
            }
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        return messages.toString();
    }

    /** 未知错误只保留简短异常摘要，避免整条播放链路日志直接塞进消息卡片。 */
    private static String causeSummary(Throwable failure) {
        Throwable current = failure;
        String summary = "";
        for (int depth = 0; current != null && depth < 8; depth++) {
            String message = current.getMessage();
            summary = message == null || message.isBlank()
                    ? current.getClass().getSimpleName()
                    : current.getClass().getSimpleName() + ": " + message;
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
        }
        if (summary.length() > 140) {
            summary = summary.substring(0, 140) + "…";
        }
        return summary;
    }

    private volatile boolean loggedIn;

    /** 当前是否处于登录状态（VIP 歌曲判定用）。 */
    public boolean isLoggedIn() {
        return loggedIn;
    }

    /** 更新登录状态；同时清空会话缓存，使相关列表重新获取。 */
    public void setLoggedIn(boolean value) {
        if (this.loggedIn != value) {
            this.loggedIn = value;
            this.nickname = null;
            playlistsFuture = null;
            createdPlaylistsFuture = null;
            songsFutures.clear();
            localPlaylistCounts.clear();
            millionFuture = null;
            likeFuture = null;
        }
    }

    private volatile CompletableFuture<List<PlaylistInfo>> createdPlaylistsFuture;

    /** 账号创建的歌单（按会话缓存，登录状态变化时清空）。 */
    public CompletableFuture<List<PlaylistInfo>> createdPlaylists() {
        if (!loggedIn) {
            // 登录前不缓存空结果，否则登录后弹窗会一直显示「还没有创建的歌单」。
            return CompletableFuture.completedFuture(List.of());
        }
        var existing = createdPlaylistsFuture;
        if (existing != null && !existing.isCompletedExceptionally()) {
            return existing;
        }
        createdPlaylistsFuture = source.fetchCreatedPlaylists().thenApply(this::mergeLocalPlaylistCounts);
        return createdPlaylistsFuture;
    }

    /** 从账号自己的某个歌单中移除歌曲（按 dirid）。 */
    public CompletableFuture<Boolean> delSongFromPlaylist(String songMid, int dirid) {
        return source.delSongFromPlaylist(songMid, dirid);
    }

    /** 从歌单的磁盘缓存中移除歌曲（删除成功后立即调用）。 */
    public void forgetSongInPlaylist(String playlistId, String songMid) {
        if (playlistId == null || playlistId.isBlank() || songMid == null) {
            return;
        }
        String name = "songs_" + playlistId + ".json";
        List<SongInfo> current = readCache(name, SONG_LIST);
        if (current == null) {
            return;
        }
        List<SongInfo> updated = new ArrayList<>(current.size());
        for (SongInfo song : current) {
            if (!song.mid().equals(songMid)) {
                updated.add(song);
            }
        }
        if (updated.size() != current.size()) {
            writeCache(name, updated);
        }
        // 重新打开歌单时必须读取更新后的磁盘缓存，而不是旧的 future。
        songsFutures.remove(playlistId);
    }

    /** 向歌单的磁盘缓存中添加歌曲（添加成功后立即调用）。 */
    public void rememberSongInPlaylist(String playlistId, SongInfo song) {
        if (playlistId == null || playlistId.isBlank() || song == null) {
            return;
        }
        String name = "songs_" + playlistId + ".json";
        List<SongInfo> current = readCache(name, SONG_LIST);
        if (current == null) {
            return;   // 还没有缓存：留给下一次真正的拉取。
        }
        if (current.stream().anyMatch(s -> s.mid().equals(song.mid()))) {
            return;
        }
        List<SongInfo> updated = new ArrayList<>(current.size() + 1);
        updated.add(song);
        updated.addAll(current);
        writeCache(name, updated);
        songsFutures.remove(playlistId);
    }

    /** 从磁盘缓存读取歌单歌曲（尚未缓存时返回 null）。 */
    public List<SongInfo> cachedSongs(String playlistId) {
        return readCache("songs_" + playlistId + ".json", SONG_LIST);
    }

    /**
     * 本地增删歌曲后立即更新歌单数量：同步内存 future 和磁盘歌单缓存，
     * 并在本会话内覆盖之后到达的旧刷新结果。
     */
    public void setPlaylistSongCount(String playlistId, int songCount) {
        if (playlistId == null || playlistId.isBlank()) {
            return;
        }
        int count = Math.max(0, songCount);
        localPlaylistCounts.put(playlistId, count);
        playlistsFuture = updatePlaylistCount(playlistsFuture, playlistId, count);
        createdPlaylistsFuture = updatePlaylistCount(createdPlaylistsFuture, playlistId, count);
        List<PlaylistInfo> cached = readCache("playlists.json", PLAYLIST_LIST);
        if (cached != null) {
            List<PlaylistInfo> updated = replacePlaylistCount(cached, playlistId, count);
            if (updated != null) {
                writePlaylistsCache(updated);
            }
        }
    }

    /** 向账号自己的某个歌单中添加歌曲（按 dirid）。 */
    public CompletableFuture<Boolean> addSongToPlaylist(String songMid, int dirid) {
        return source.addSongToPlaylist(songMid, dirid);
    }

    /** 账号歌单列表在触发后台刷新前的有效期。 */
    private static final long PLAYLISTS_TTL_MS = 300_000L;

    /** 后台刷新拿到新的歌单列表时通知。 */
    private volatile java.util.function.Consumer<List<PlaylistInfo>> playlistsListener;
    private volatile long playlistsFetchedAt;

    public void setPlaylistsListener(java.util.function.Consumer<List<PlaylistInfo>> listener) {
        this.playlistsListener = listener;
    }

    public CompletableFuture<List<PlaylistInfo>> playlists() {
        if (!loggedIn) {
            // 未登录：只显示磁盘上已有的内容，绝不请求歌单。
            if (playlistsFuture == null) {
                List<PlaylistInfo> cached = readCache("playlists.json", PLAYLIST_LIST);
                playlistsFuture = CompletableFuture.completedFuture(
                        mergeLocalPlaylistCounts(cached != null ? cached : List.of()));
            }
            return playlistsFuture;
        }
        if (playlistsFuture == null) {
            List<PlaylistInfo> cached = readCache("playlists.json", PLAYLIST_LIST);
            if (cached == null || cached.isEmpty()) {
                // 当内置歌单的歌曲已在磁盘上时，用它们回退：这仍算“已有歌单”，
                // 因此重启后会直接从缓存打开。
                cached = cachedBuiltinPlaylists();
            }
            cached = dedupePlaylists(cached);
            cached = mergeLocalPlaylistCounts(cached);
            if (!cached.isEmpty()) {
                // 立即返回缓存列表，并在后台刷新。
                playlistsFuture = CompletableFuture.completedFuture(cached);
                playlistsFetchedAt = System.currentTimeMillis();
                refreshPlaylistsInBackground();
            } else {
                playlistsFuture = source.fetchPlaylists()
                        .thenApply(this::mergeLocalPlaylistCounts)
                        .whenComplete((result, error) -> {
                            if (error != null) {
                                playlistsFuture = null; // 失败后允许再次重试
                            } else {
                                writePlaylistsCache(result);
                                playlistsFetchedAt = System.currentTimeMillis();
                            }
                        });
            }
        } else if (System.currentTimeMillis() - playlistsFetchedAt > PLAYLISTS_TTL_MS) {
            // 已过期：继续返回缓存列表，同时在后台刷新。
            refreshPlaylistsInBackground();
        }
        return playlistsFuture;
    }

    /** 拉取歌单列表并发布（写入磁盘缓存 + 通知 UI 监听器）。 */
    private void refreshPlaylistsInBackground() {
        playlistsFetchedAt = System.currentTimeMillis();
        source.fetchPlaylists().thenAccept(fetched -> {
            if (fetched == null) {
                return;
            }
            List<PlaylistInfo> cleaned = mergeLocalPlaylistCounts(dedupePlaylists(fetched));
            writePlaylistsCache(cleaned);
            playlistsFuture = CompletableFuture.completedFuture(cleaned);
            playlistsFetchedAt = System.currentTimeMillis();
            var listener = playlistsListener;
            if (listener != null) {
                listener.accept(cleaned);
            }
        }).exceptionally(error -> {
            NanaMusicPlayer.LOGGER.warn("[music] playlist refresh failed", error);
            return null;
        });
    }

    /** 最近一次已知的 VIP 状态（首次检查成功前为 null）。 */
    private volatile Boolean vipCache;
    private volatile long vipCheckedAt;
    private volatile String vipKindCache = "";

    public CompletableFuture<Boolean> checkVip() {
        return checkVipKind().thenApply(kind -> !kind.isEmpty());
    }

    /** 账号的 VIP 等级："svip"、"star"、"vip" 或 ""（检查结果会更新缓存）。 */
    public CompletableFuture<String> checkVipKind() {
        return source.checkVipKind().thenApply(kind -> {
            String value = kind == null ? "" : kind;
            vipKindCache = value;
            vipCache = !value.isEmpty();
            vipCheckedAt = System.currentTimeMillis();
            return value;
        });
    }

    /** 缓存的 VIP 等级（没有或尚未检查时为 ""）。 */
    public String cachedVipKind() {
        return vipKindCache;
    }

    /** 缓存的 VIP 状态足够新、可以跳过再次请求时返回 true。 */
    public boolean vipFresh(long ttlMs) {
        return vipCache != null
                && System.currentTimeMillis() - vipCheckedAt < ttlMs;
    }

    /** 用于即时显示的缓存 VIP 状态（从未检查时为 null）。 */
    public Boolean cachedVip() {
        return vipCache;
    }

    /** 登录凭证续期后清空会员缓存，让界面和房间状态重新探测。 */
    public void invalidateVipCache() {
        vipCache = null;
        vipKindCache = "";
        vipCheckedAt = 0L;
    }

    /** 在已加载的歌单缓存中查找歌曲（不发起网络请求）。 */
    public SongInfo findLoadedSong(String mid) {
        for (var future : songsFutures.values()) {
            if (!future.isDone() || future.isCompletedExceptionally()) {
                continue;
            }
            var songs = future.getNow(null);
            if (songs == null) {
                continue;
            }
            for (var song : songs) {
                if (song.mid().equals(mid)) {
                    return song;
                }
            }
        }
        return null;
    }

    /** 使用浏览器 Cookie 登录。 */
    public CompletableFuture<Boolean> loginWithCookie(String rawCookie) {
        return source.loginWithCookie(rawCookie);
    }

    /** 「我喜欢」歌单的内置 id（与 UI 入口一致）。 */
    public static final String LIKE_PLAYLIST_ID = "__like__";
    /** 「我喜欢」行显示的名称。 */
    public static final String LIKE_PLAYLIST_NAME = "我喜欢";

    /** 该账号的「我喜欢」歌单是否曾经成功解析出歌曲。 */
    private volatile boolean likeAvailable;
    /** 最近一次从网络拉取「我喜欢」列表的时间（当前仅记录，未用于限流刷新）。 */
    private volatile long likeFetchedAt;
    private static final long LIKE_REFRESH_MIN_INTERVAL_MS = 120_000L;

    public boolean likeAvailable() {
        return likeAvailable;
    }

    /** 「我喜欢」歌单的内存 future（避免每次打开窗口都重新下载）。 */
    private volatile CompletableFuture<List<SongInfo>> likeFuture;

    /** 加载「我喜欢」歌单：优先使用内存/磁盘缓存，未命中时再请求网络。 */
    public CompletableFuture<List<SongInfo>> likeSongs() {
        String cacheName = "songs_" + LIKE_PLAYLIST_ID + ".json";
        var existing = likeFuture;
        if (existing != null && existing.isDone() && !existing.isCompletedExceptionally()) {
            return existing;
        }
        if (!loggedIn) {
            List<SongInfo> cached = readCache(cacheName, SONG_LIST);
            likeFuture = CompletableFuture.completedFuture(cached != null ? cached : List.of());
            likeAvailable = cached != null && !cached.isEmpty();
            setLikedMids(cached);
            return likeFuture;
        }
        List<SongInfo> cached = readCache(cacheName, SONG_LIST);
        if (cached != null && !cached.isEmpty()) {
            // 磁盘缓存优先：首次拉取之后不再发起网络请求。
            likeFuture = CompletableFuture.completedFuture(cached);
            likeAvailable = true;
            setLikedMids(cached);
            return likeFuture;
        }
        likeFuture = source.fetchLikeSongs().thenApply(list -> {
            if (!list.isEmpty()) {
                writeCache(cacheName, list);
            }
            likeAvailable = !list.isEmpty();
            likeFetchedAt = System.currentTimeMillis();
            setLikedMids(list);   // 爱心必须反映最新列表，且不重新读盘
            return list;
        }).exceptionally(error -> {
            likeFuture = null;   // 失败后允许再次重试
            return List.<SongInfo>of();
        });
        return likeFuture;
    }

    /** 「我喜欢」歌单是否已缓存到磁盘。 */
    public boolean hasLikeCache() {
        return readCache("songs_" + LIKE_PLAYLIST_ID + ".json", SONG_LIST) != null;
    }

    /** 强制重新拉取「我喜欢」歌单（丢弃内存和磁盘缓存）。 */
    public CompletableFuture<List<SongInfo>> refreshLikeSongs() {
        likeFuture = null;
        try {
            java.nio.file.Files.deleteIfExists(
                    MusicCache.metaDir().resolve("songs_" + LIKE_PLAYLIST_ID + ".json"));
        } catch (Exception ignored) {
        }
        return likeSongs();
    }

    /** 缓存的「我喜欢」歌曲（没有缓存时返回 null）。 */
    public List<SongInfo> likeCachedSongs() {
        return readCache("songs_" + LIKE_PLAYLIST_ID + ".json", SONG_LIST);
    }

    private static final String LIKE_CACHE_NAME = "songs_" + LIKE_PLAYLIST_ID + ".json";

    /** 已喜欢歌曲 mid 的集合；null 表示尚未加载（加载不在渲染线程上执行）。 */
    private volatile java.util.Set<String> likedMidsCache;
    private volatile boolean likedMidsLoading;
    private volatile Runnable onLikedMidsReady;

    /** 异步加载完成后回调（UI 用来刷新爱心）。 */
    public void setOnLikedMidsReady(Runnable callback) {
        this.onLikedMidsReady = callback;
    }

    /**
     * 爱心判定：已加载时直接返回内存 Set；
     * 未加载时先返回空集并在后台异步读盘，绝不在渲染线程同步读缓存。
     */
    public java.util.Set<String> likedMids() {
        var cache = likedMidsCache;
        if (cache != null) {
            return cache;
        }
        ensureLikedMidsLoaded();
        return java.util.Collections.emptySet();
    }

    private void ensureLikedMidsLoaded() {
        if (likedMidsCache != null || likedMidsLoading) {
            return;
        }
        likedMidsLoading = true;
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            List<SongInfo> liked = likeCachedSongs();
            var built = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
            if (liked != null) {
                for (SongInfo song : liked) {
                    built.add(song.mid());
                }
            }
            return built;
        }).thenAccept(built -> {
            likedMidsCache = built;
            likedMidsLoading = false;
            var callback = onLikedMidsReady;
            if (callback != null) {
                callback.run();
            }
        }).exceptionally(error -> {
            likedMidsLoading = false;
            return null;
        });
    }

    /** 用新的「我喜欢」列表直接替换内存 Set（异步结果回来时调用，避免再读盘）。 */
    public void setLikedMids(List<SongInfo> liked) {
        var built = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        if (liked != null) {
            for (SongInfo song : liked) {
                built.add(song.mid());
            }
        }
        likedMidsCache = built;
        likedMidsLoading = false;
        var callback = onLikedMidsReady;
        if (callback != null) {
            callback.run();
        }
    }

    public void invalidateLikedMids() {
        likedMidsCache = null;
    }

    /** 将歌曲插入本地「我喜欢」缓存头部（服务端调用并行执行）。 */
    public void addLikedSongLocal(SongInfo song) {
        if (song == null || song.mid().isBlank()) {
            return;
        }
        List<SongInfo> current = likeCachedSongs();
        List<SongInfo> updated = new ArrayList<>();
        updated.add(song);
        if (current != null) {
            for (SongInfo existing : current) {
                if (!existing.mid().equals(song.mid())) {
                    updated.add(existing);
                }
            }
        }
        writeCache(LIKE_CACHE_NAME, updated);
        // 增量更新内存 Set，避免下一次重绘时再同步读盘。
        var cache = likedMidsCache;
        if (cache != null) {
            cache.add(song.mid());
        }
    }

    /** 从本地「我喜欢」缓存中移除歌曲。 */
    public void removeLikedSongLocal(String mid) {
        if (mid == null || mid.isBlank()) {
            return;
        }
        List<SongInfo> current = likeCachedSongs();
        if (current == null) {
            return;
        }
        List<SongInfo> updated = new ArrayList<>(current.size());
        for (SongInfo song : current) {
            if (!song.mid().equals(mid)) {
                updated.add(song);
            }
        }
        writeCache(LIKE_CACHE_NAME, updated);
        // 增量更新内存 Set，避免下一次重绘时再同步读盘。
        var cache = likedMidsCache;
        if (cache != null) {
            cache.remove(mid);
        }
    }

    // ---- 百万收藏（官方歌单 211111） --------------------------------------

    /** 官方「百万收藏」歌单行的内置 id。 */
    public static final String MILLION_PLAYLIST_ID = "__million__";
    /** 侧栏顶部歌单中显示的名称。 */
    public static final String MILLION_PLAYLIST_NAME = "百万收藏";
    /** 官方歌单的 QQ 音乐 disstid。 */
    private static final String MILLION_DISSID = "211111";
    /**
     * 官方歌单的缓存 TTL 常量（10 分钟）。上游会在一天内轮换该歌单（实测约 30 分钟内
     * 50 首仅 6 首重合），因此不能整天缓存，否则会与手机端列表明显不同。
     * 注意：{@link #millionSongs()} 目前实际按本地午夜判断缓存是否新鲜，并未引用此常量。
     */
    private static final long MILLION_TTL_MS = 10L * 60L * 1000L;

    private volatile CompletableFuture<List<SongInfo>> millionFuture;

    /**
     * 加载「百万收藏」：本会话已有成功结果时直接复用；否则未登录时返回磁盘缓存，
     * 登录状态下仅当缓存文件是在本地当天（午夜之后）生成时复用，否则重新请求。
     */
    public CompletableFuture<List<SongInfo>> millionSongs() {
        if (!com.nana.musicplayer.config.MusicPlayerConfig.millionPlaylistEnabled()) {
            List<SongInfo> cached = millionCachedSongs();
            return CompletableFuture.completedFuture(cached != null ? cached : List.of());
        }
        String cacheName = "songs_" + MILLION_PLAYLIST_ID + ".json";
        var existing = millionFuture;
        if (existing != null && existing.isDone() && !existing.isCompletedExceptionally()) {
            return existing;
        }
        List<SongInfo> cached = readCache(cacheName, SONG_LIST);
        if (!loggedIn) {
            millionFuture = CompletableFuture.completedFuture(cached != null ? cached : List.of());
            return millionFuture;
        }
        if (cached != null && !cached.isEmpty() && isCacheFresh(cacheName, millisSinceMidnight())) {
            millionFuture = CompletableFuture.completedFuture(cached);
            return millionFuture;
        }
        millionFuture = source.fetchPlaylistSongs(MILLION_DISSID).thenApply(list -> {
            if (!list.isEmpty()) {
                writeCache(cacheName, list);
            }
            return list;
        }).exceptionally(error -> {
            millionFuture = null;   // 失败后允许再次重试
            return List.<SongInfo>of();
        });
        return millionFuture;
    }

    /** 「百万收藏」歌单是否已有缓存（不判断是否为当天）。 */
    public boolean hasMillionCache() {
        return readCache("songs_" + MILLION_PLAYLIST_ID + ".json", SONG_LIST) != null;
    }

    /** 缓存的「百万收藏」歌曲（没有缓存时返回 null）。 */
    public List<SongInfo> millionCachedSongs() {
        return readCache("songs_" + MILLION_PLAYLIST_ID + ".json", SONG_LIST);
    }

    /** 强制重新拉取官方歌单，同时保留旧缓存作为回退。 */
    public CompletableFuture<List<SongInfo>> refreshMillionSongs() {
        millionFuture = null;
        String cacheName = "songs_" + MILLION_PLAYLIST_ID + ".json";
        return source.fetchPlaylistSongs(MILLION_DISSID).thenApply(list -> {
            if (!list.isEmpty()) {
                writeCache(cacheName, list);
                millionFuture = CompletableFuture.completedFuture(list);
            }
            return list;
        }).exceptionally(error -> {
            NanaMusicPlayer.LOGGER.warn("[music] refresh of the official playlist failed: {}",
                    error.getMessage());
            return List.<SongInfo>of();
        });
    }

    /** 「每日30首」行的内置 id。 */
    public static final String DAILY30_PLAYLIST_ID = "__daily30__";
    /** 歌单中显示的名称。 */
    public static final String DAILY30_PLAYLIST_NAME = "每日30首";
    /** 当前会话中「每日30首」的请求 future（失败后会清空以便重试）。 */
    private volatile CompletableFuture<List<SongInfo>> daily30Future;

    /**
     * 加载「每日30首」。列表只在午夜变化，因此本地午夜之后生成的磁盘缓存当天可复用；
     * 本会话已有成功结果时直接复用，不再检查缓存新鲜度。
     */
    public CompletableFuture<List<SongInfo>> daily30Songs() {
        if (!com.nana.musicplayer.config.MusicPlayerConfig.daily30PlaylistEnabled()) {
            List<SongInfo> cached = daily30CachedSongs();
            return CompletableFuture.completedFuture(cached != null ? cached : List.of());
        }
        String cacheName = "songs_" + DAILY30_PLAYLIST_ID + ".json";
        var existing = daily30Future;
        if (existing != null && existing.isDone() && !existing.isCompletedExceptionally()) {
            return existing;
        }
        List<SongInfo> cached = readCache(cacheName, SONG_LIST);
        if (!loggedIn) {
            daily30Future = CompletableFuture.completedFuture(cached != null ? cached : List.of());
            return daily30Future;
        }
        if (cached != null && !cached.isEmpty() && isCacheFresh(cacheName, millisSinceMidnight())) {
            daily30Future = CompletableFuture.completedFuture(cached);
            return daily30Future;
        }
        daily30Future = fetchDailyWithRetry(2).thenApply(list -> {
            if (list != null && !list.isEmpty()) {
                writeCache(cacheName, list);
            }
            return list == null ? List.<SongInfo>of() : list;
        }).exceptionally(error -> {
            daily30Future = null;   // 失败后允许再次重试
            return List.<SongInfo>of();
        });
        return daily30Future;
    }

    /** 调用每日歌单接口；返回空时重试几次。 */
    private CompletableFuture<List<SongInfo>> fetchDailyWithRetry(int attemptsLeft) {
        return source.fetchDailySongs().thenCompose(list -> {
            if (list != null && !list.isEmpty()) {
                return CompletableFuture.completedFuture(list);
            }
            if (attemptsLeft <= 0) {
                return CompletableFuture.completedFuture(List.<SongInfo>of());
            }
            return CompletableFuture.supplyAsync(() -> null,
                            CompletableFuture.delayedExecutor(700, java.util.concurrent.TimeUnit.MILLISECONDS))
                    .thenCompose(ignored -> fetchDailyWithRetry(attemptsLeft - 1));
        });
    }

    /**
     * 播放来自房间命令的歌曲：URL 由切歌的成员提供，因此无需查询元数据
     * （接收端直接下载并播放）。
     */
    public void playRemote(SongInfo song, String url, long positionMs) {
        if (song == null || url == null || url.isBlank()) {
            return;
        }
        long requestId = playRequestId.incrementAndGet();
        controller.adoptRemote(song);
        String extension = url.contains(".flac") ? "flac" : "mp3";
        try {
            AudioDownloader.downloadIfMissing(url, MusicCache.songFile(song.mid() + "_room", extension))
                    .whenComplete((path, error) -> {
                        if (requestId != playRequestId.get()) {
                            return;
                        }
                        if (error != null || path == null) {
                            NanaMusicPlayer.LOGGER.warn("[room] failed to download synced track {}",
                                    song.title(), error);
                            notifySongFailed(requestId, song, playbackFailureReason(error, song));
                            return;
                        }
                        if (startPlaybackFile(path, song, requestId, null, positionMs)) {
                            NanaMusicPlayer.LOGGER.info("[room] playing synced track: {}", song.title());
                        }
                    });
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[room] failed to start synced playback for {}",
                    song.title(), error);
            notifySongFailed(requestId, song, playbackFailureReason(error, song));
        }
    }

    /** 缓存的「每日30首」歌曲（没有缓存时返回 null）。 */
    public List<SongInfo> daily30CachedSongs() {
        return readCache("songs_" + DAILY30_PLAYLIST_ID + ".json", SONG_LIST);
    }

    /** 使下一次「每日30首」请求重新访问网络。 */
    public void invalidateDaily30() {
        daily30Future = null;
    }

    /** 自本地午夜起经过的毫秒数：用作「当日缓存」的新鲜度界限。 */
    private static long millisSinceMidnight() {
        java.time.ZonedDateTime now = java.time.ZonedDateTime.now();
        return Math.max(1L, java.time.Duration.between(
                now.toLocalDate().atStartOfDay(now.getZone()).withZoneSameInstant(now.getZone()),
                now).toMillis());
    }

    /** 缓存文件的年龄小于 {@code ttlMs} 时返回 true。 */
    private boolean isCacheFresh(String cacheName, long ttlMs) {
        try {
            var path = MusicCache.metaDir().resolve(cacheName);
            if (!java.nio.file.Files.isRegularFile(path)) {
                return false;
            }
            long age = System.currentTimeMillis()
                    - java.nio.file.Files.getLastModifiedTime(path).toMillis();
            return age >= 0 && age < ttlMs;
        } catch (Exception e) {
            return false;
        }
    }

    /** 续期已保存的 musickey（长期登录）。 */
    public CompletableFuture<Boolean> refreshLogin() {
        return source.refreshLogin();
    }

    public CompletableFuture<Boolean> checkLoginValid() {
        return source.checkLoginValid();
    }

    /** 缓存的昵称，使个人资料卡打开后可以立即显示。 */
    private volatile String nickname;
    private static final String NICKNAME_CONTEXT = "nickname";

    private static java.nio.file.Path nicknameFile() {
        return MusicCache.metaDir().resolve("nickname.json");
    }

    public CompletableFuture<String> fetchNickname() {
        if (nickname != null && !nickname.isBlank()) {
            return CompletableFuture.completedFuture(nickname);
        }
        String cached = readNicknameCache();
        if (cached != null && !cached.isBlank()) {
            // 先显示缓存的名字，然后在后台刷新。
            nickname = cached;
            refreshNickname();
            return CompletableFuture.completedFuture(cached);
        }
        return refreshNickname();
    }

    private CompletableFuture<String> refreshNickname() {
        return source.fetchNickname().thenApply(value -> {
            if (value != null && !value.isBlank()) {
                nickname = value;
                writeNicknameCache(value);
            }
            return value == null ? "" : value;
        });
    }

    private static String readNicknameCache() {
        try {
            java.nio.file.Path file = nicknameFile();
            if (!java.nio.file.Files.isRegularFile(file)) {
                return null;
            }
            return LocalCrypto.readPrivate(file, NICKNAME_CONTEXT);
        } catch (Exception error) {
            return null;
        }
    }

    private static void writeNicknameCache(String value) {
        try {
            java.nio.file.Files.createDirectories(nicknameFile().getParent());
            if (!LocalCrypto.writePrivate(nicknameFile(), value, NICKNAME_CONTEXT)) {
                NanaMusicPlayer.LOGGER.warn("[music] failed to encrypt nickname cache");
            }
        } catch (Exception error) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to cache nickname", error);
        }
    }

    /** 最近一次扫码登录失败的原因（未知时为 ""）。 */
    public String loginError() {
        if (source instanceof HttpMusicSource http) {
            return http.lastLoginError();
        }
        return "";
    }

    /** 若数据源是 {@link HttpMusicSource}，则委托它完成扫码登录；其他实现直接返回 false。 */
    public CompletableFuture<Boolean> completeLogin() {
        if (source instanceof HttpMusicSource http) {
            return http.completeLogin();
        }
        return CompletableFuture.completedFuture(false);
    }

    public CompletableFuture<Boolean> checkLoggedIn() {
        return source.checkLoggedIn();
    }

    public CompletableFuture<List<SongInfo>> search(String keyword) {
        return source.fetchSearch(keyword);
    }

    public CompletableFuture<List<SongInfo>> search(String keyword, int pageNo) {
        return source.fetchSearch(keyword, pageNo);
    }

    public CompletableFuture<List<PlaylistInfo>> searchPlaylists(String keyword, int pageNo) {
        return source.fetchSearchPlaylists(keyword, pageNo);
    }

    public CompletableFuture<List<SongInfo>> songs(String playlistId) {
        return songsFutures.computeIfAbsent(playlistId, id -> {
            List<SongInfo> cached = readCache("songs_" + id + ".json", SONG_LIST);
            if (cached != null && !cached.isEmpty()) {
                source.fetchSongs(id)
                        .thenAccept(list -> writeCache("songs_" + id + ".json", list))
                        .exceptionally(error -> {
                            NanaMusicPlayer.LOGGER.warn("[music] song refresh failed for {}", id, error);
                            return null;
                        });
                return CompletableFuture.completedFuture(cached);
            }
            return source.fetchSongs(id).whenComplete((result, error) -> {
                if (error != null) {
                    songsFutures.remove(id);
                } else {
                    writeCache("songs_" + id + ".json", result);
                }
            });
        });
    }

    /** 清空内存中的歌单列表缓存；下次调用会重新读取磁盘缓存，必要时再发起网络请求。 */
    public void clearPlaylistCache() {
        playlistsFuture = null;
    }

    /** 清空会话缓存（例如切换账号后）。 */
    public void clearCaches() {
        playlistsFuture = null;
        createdPlaylistsFuture = null;
        songsFutures.clear();
        millionFuture = null;
        likeFuture = null;
        preloaded.clear();
    }

    // ---- 后台预加载歌单 ----------------------------------------------------

    /** 登录后最多预热多少个歌单（每个歌单可能需要一次或多次分页请求）。 */
    private static final int MAX_PRELOAD_PLAYLISTS = 12;
    /** 两次歌单预加载之间的间隔：上游会限制突发请求。 */
    private static final long PRELOAD_GAP_MS = 400;

    /** 本次会话已预热的歌单，重新登录时不会再次请求。 */
    private final java.util.Set<String> preloaded = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 在后台加载并缓存指定歌单的歌曲列表。
     *
     * <p>逐个歌单执行，中间留有短暂间隔；结果写入磁盘缓存并记录日志，
     * 因此之后打开任意歌单都能立即显示——UI 通过 {@link #songs(String)}
     * 读取同一份缓存。</p>
     */
    public void preloadPlaylistSongs(List<PlaylistInfo> playlists) {
        if (playlists == null || playlists.isEmpty()) {
            return;
        }
        List<PlaylistInfo> targets = playlists.stream()
                .filter(playlist -> playlist.songCount() > 0)
                .filter(playlist -> !LIKE_PLAYLIST_ID.equals(playlist.id()))
                .filter(playlist -> !MILLION_PLAYLIST_ID.equals(playlist.id()))
                .filter(playlist -> !preloaded.contains(playlist.id()))
                .limit(MAX_PRELOAD_PLAYLISTS)
                .toList();
        if (targets.isEmpty()) {
            return;
        }
        NanaMusicPlayer.LOGGER.info("[music] preloading songs of {} playlist(s)", targets.size());
        preloadNextPlaylist(targets, 0);
    }

    private void preloadNextPlaylist(List<PlaylistInfo> targets, int index) {
        if (index >= targets.size()) {
            NanaMusicPlayer.LOGGER.info("[music] playlist preload finished");
            return;
        }
        PlaylistInfo playlist = targets.get(index);
        // 去重用 dirId（自建歌单唯一），拉取与缓存用 detailId（CgiGetDiss 要 disstid）。
        if (!preloaded.add(playlist.id())) {
            preloadNextPlaylist(targets, index + 1);
            return;
        }
        String id = playlist.detailIdOrId();
        source.fetchSongs(id)
                .thenAccept(songs -> {
                    if (!songs.isEmpty()) {
                        writeCache("songs_" + id + ".json", songs);
                    }
                    // 让下次打开这个歌单时读取刚写入的缓存，
                    // 而不是过期的内存 future。
                    songsFutures.remove(id);
                    NanaMusicPlayer.LOGGER.info("[music] preloaded '{}' ({} songs)",
                            playlist.name(), songs.size());
                })
                .whenComplete((ignored, error) -> {
                    if (error != null) {
                        NanaMusicPlayer.LOGGER.warn("[music] preload failed for '{}': {}",
                                playlist.name(), error.getMessage());
                    }
                    CompletableFuture.runAsync(() -> preloadNextPlaylist(targets, index + 1),
                            CompletableFuture.delayedExecutor(PRELOAD_GAP_MS,
                                    java.util.concurrent.TimeUnit.MILLISECONDS));
                });
    }

    // ---- 磁盘缓存 ----------------------------------------------------------

    /**
     * 根据已缓存的歌曲文件构建内置歌单（"百万收藏" / "我喜欢"）。
     * 当 playlists.json 缺失或为空时使用，使重启后可以立即渲染。
     */
    private List<PlaylistInfo> cachedBuiltinPlaylists() {
        List<PlaylistInfo> builtin = new java.util.ArrayList<>();
        List<SongInfo> million = readCache("songs_" + MILLION_PLAYLIST_ID + ".json", SONG_LIST);
        if (million != null && !million.isEmpty()) {
            builtin.add(new PlaylistInfo(MILLION_PLAYLIST_ID, "百万收藏", "每周更新",
                    million.size(), million.get(0).coverUrl()));
        }
        List<SongInfo> like = readCache("songs_" + LIKE_PLAYLIST_ID + ".json", SONG_LIST);
        if (like != null && !like.isEmpty()) {
            builtin.add(new PlaylistInfo(LIKE_PLAYLIST_ID, "我喜欢", "",
                    like.size(), like.get(0).coverUrl()));
        }
        return builtin;
    }

    /** 按 id 去重歌单（服务端列表可能重复内置歌单）。 */
    private static List<PlaylistInfo> dedupePlaylists(List<PlaylistInfo> playlists) {
        java.util.LinkedHashMap<String, PlaylistInfo> unique = new java.util.LinkedHashMap<>();
        for (PlaylistInfo playlist : playlists) {
            if (playlist != null && playlist.id() != null) {
                unique.putIfAbsent(playlist.id(), playlist);
            }
        }
        return new java.util.ArrayList<>(unique.values());
    }

    /** 把列表中某个歌单的数量替换为 {@code songCount}；没有变化时返回 null。 */
    private static List<PlaylistInfo> replacePlaylistCount(List<PlaylistInfo> playlists,
                                                           String playlistId, int songCount) {
        if (playlists == null) {
            return null;
        }
        boolean changed = false;
        List<PlaylistInfo> updated = new ArrayList<>(playlists.size());
        for (PlaylistInfo playlist : playlists) {
            if (playlist != null && playlistId.equals(playlist.id())
                    && playlist.songCount() != songCount) {
                updated.add(new PlaylistInfo(playlist.id(), playlist.name(), playlist.subtitle(),
                        Math.max(0, songCount), playlist.coverUrl(), playlist.detailId()));
                changed = true;
            } else {
                updated.add(playlist);
            }
        }
        return changed ? updated : null;
    }

    /** 已完成的内存歌单 future 同步替换数量；未完成或失败时保持原 future。 */
    private static CompletableFuture<List<PlaylistInfo>> updatePlaylistCount(
            CompletableFuture<List<PlaylistInfo>> future, String playlistId, int songCount) {
        if (future == null || !future.isDone() || future.isCompletedExceptionally()) {
            return future;
        }
        List<PlaylistInfo> current = future.getNow(null);
        List<PlaylistInfo> updated = replacePlaylistCount(current, playlistId, songCount);
        return updated == null ? future : CompletableFuture.completedFuture(updated);
    }

    /** 把本会话本地增删后的数量合并到服务端刷新结果，避免旧数量覆盖界面。 */
    private List<PlaylistInfo> mergeLocalPlaylistCounts(List<PlaylistInfo> playlists) {
        if (playlists == null || localPlaylistCounts.isEmpty()) {
            return playlists;
        }
        boolean changed = false;
        List<PlaylistInfo> updated = new ArrayList<>(playlists.size());
        for (PlaylistInfo playlist : playlists) {
            Integer count = playlist == null ? null : localPlaylistCounts.get(playlist.id());
            if (playlist != null && count != null && playlist.songCount() != count) {
                updated.add(new PlaylistInfo(playlist.id(), playlist.name(), playlist.subtitle(),
                        Math.max(0, count), playlist.coverUrl(), playlist.detailId()));
                changed = true;
            } else {
                updated.add(playlist);
            }
        }
        return changed ? updated : playlists;
    }

    private void writePlaylistsCache(List<PlaylistInfo> playlists) {
        // 绝不用空结果覆盖可用的缓存：拉取失败/为空时否则会留下 0 字节文件，
        // 并导致每次打开都强制发起网络请求。
        if (playlists == null || playlists.isEmpty()) {
            return;
        }
        writeCache("playlists.json", playlists);
    }

    private void writeCache(String name, Object value) {
        try {
            MusicCache.ensureDirs();
            Path file = MusicCache.metaDir().resolve(name);
            // LocalCrypto 内部用临时文件原子替换，避免并发读取看到截断文件，同时加密磁盘内容。
            if (!LocalCrypto.writePrivate(file, GSON.toJson(value), "library-cache")) {
                NanaMusicPlayer.LOGGER.warn("[music] failed to encrypt cache {}", name);
            }
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to write cache {}", name, e);
        }
    }

    private <T> T readCache(String name, Type type) {
        try {
            Path file = MusicCache.metaDir().resolve(name);
            if (!Files.isRegularFile(file)) {
                return null;
            }
            String json = LocalCrypto.readPrivate(file, "library-cache");
            if (json == null || json.isBlank()) {
                return null;
            }
            return GSON.fromJson(json, type);
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to read cache {}", name, e);
            return null;
        }
    }

    /**
     * 确保歌曲已缓存到本地，并开始播放。
     *
     * @param mid          远端歌曲 mid（用于获取 URL）
     * @param cacheName    本地缓存文件名（随音质不同）
     * @param extension    音频扩展名，例如 "mp3"
     * @param durationHint 歌曲时长（秒）；当解码器无法提供帧数时使用（如 MP3）
     */
    public CompletableFuture<Path> playSong(String mid, String cacheName, String extension, float durationHint) {
        Path target = MusicCache.songFile(cacheName, extension);
        return source.fetchSongUrl(mid)
                .thenCompose(url -> AudioDownloader.downloadIfMissing(url, target))
                .thenApply(path -> {
                    player.play(path, durationHint);
                    return path;
                });
    }

    public CompletableFuture<Path> playSong(String mid, String extension, float durationHint) {
        return playSong(mid, mid, extension, durationHint);
    }

    public CompletableFuture<Path> playSong(String mid, String extension) {
        return playSong(mid, mid, extension, 0f);
    }

    public void dispose() {
        cancelPendingPlayback();
        player.stop();
    }
}

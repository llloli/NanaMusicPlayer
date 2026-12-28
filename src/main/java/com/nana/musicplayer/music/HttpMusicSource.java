package com.nana.musicplayer.music;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nana.musicplayer.NanaMusicPlayer;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * QQ 音乐数据源（纯 Java 直连，不再经过内置 Python 服务）。
 *
 * <p>所有请求都经 {@link com.nana.musicplayer.api.QQMusicClient} 发到 QQ 音乐的 CGI：
 * 歌单 / 搜索 / 播放地址 / 歌词 / 账号信息；扫码登录在
 * {@link com.nana.musicplayer.api.QqLogin}，凭证持久化在 {@link LoginStore}，
 * 每次请求由 {@code QQMusicClient} 自动带上 {@code qq} / {@code authst}。</p>
 *
 * <p>响应结构：CGI 的 {@code req_0} 节点，{@code code == 0} 为成功；歌曲字段见
 * {@link #toSong(com.google.gson.JsonObject)}。</p>
 */
public final class HttpMusicSource implements MusicSource {
    private static final java.util.Map<String, Long> SONG_IDS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Integer> SONG_TYPES =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** QQ 音乐接口的歌曲文件类型 id（对应 {@code SongFileType} 枚举顺序）。 */
    private static final int FILE_TYPE_MP3_128 = 13;
    private static final int FILE_TYPE_MP3_320 = 12;
    private static final int FILE_TYPE_FLAC = 7;

    /** 分页请求歌单/歌曲时每页的数量（上游单页最多接受 500）。 */
    private static final int PAGE_SIZE = 500;
    private static final int MAX_PAGES = 12;

    /** 当前二维码登录会话的标识符。 */
    private volatile String qrIdentifier;
    /** 已产出凭证的二维码会话：永远不会对它再次认证。 */
    private volatile String completedQr;
    /** 防止轮询请求重叠（每次 DONE 都会让手机再次确认登录）。 */
    private final java.util.concurrent.atomic.AtomicBoolean polling =
            new java.util.concurrent.atomic.AtomicBoolean();
    /** 已完成的二维码登录返回的凭证（由 {@link #completeLogin()} 保存）。 */
    private volatile JsonObject pendingCredential;
    /** 当前二维码会话是否报告过“已扫码，等待确认”。 */
    private volatile boolean qrScanned;
    /** 二维码事件记录（当前仅在重置会话时恢复为 -1，未用于日志去重）。 */
    private static volatile int lastQrEvent = -1;
    /** 最近一次二维码登录失败的消息（未失败时为 ""）。 */
    private volatile String lastLoginError = "";

    /** 最近一次二维码登录失败的可读原因（未知时为 ""）。 */
    public String lastLoginError() {
        return lastLoginError;
    }

    private static final java.util.concurrent.atomic.AtomicInteger AUTH_FAILURES =
            new java.util.concurrent.atomic.AtomicInteger();
    private static volatile Runnable onAuthExpired;

    public HttpMusicSource() {
        // 纯 Java 直连后端：初始化设备档案与 QIMEI（客户端环境才有 gameDirectory）。
        try {
            com.nana.musicplayer.api.QQMusicClient.get().configure(MusicCache.modDir());
        } catch (Exception ignored) {
            // 非客户端环境或 Minecraft 尚未初始化时跳过
        }
    }

    /** 仅为兼容旧调用点保留；{@code baseUrl} 已被忽略（请求由 {@code QQMusicClient} 直接发出）。 */
    public HttpMusicSource(String baseUrl) {
    }

    /** 仅为兼容旧调用点保留；参数会被忽略，账号从配置或登录存储中读取。 */
    public HttpMusicSource(String baseUrl, String uin) {
    }

    /** 请求报告凭证已失效时通知（UI 随后显示登录卡片）。 */
    public static void setOnAuthExpired(Runnable handler) {
        onAuthExpired = handler;
    }

    /** 接口返回错误时抛出的异常（携带上游 {@code code}）。 */
    public static final class ApiException extends RuntimeException {
        private final int code;

        ApiException(int code, String message) {
            super(message == null || message.isBlank() ? "api error " + code : message);
            this.code = code;
        }

        public int code() {
            return code;
        }
    }

    @Override
    public CompletableFuture<Boolean> delSongFromPlaylist(String songMid, int dirid) {
        return editPlaylistSong("DelSonglist", songMid, dirid);
    }

    @Override
    public CompletableFuture<Boolean> addSongToPlaylist(String songMid, int dirid) {
        return editPlaylistSong("AddSonglist", songMid, dirid);
    }

    @Override
    public CompletableFuture<List<SongInfo>> fetchDailySongs() {
        // 纯 Java 直连：读取账号系统目录 202（每日 30 首）。
        return CompletableFuture.supplyAsync(() -> {
            JsonObject param = new JsonObject();
            param.addProperty("dirid", 202);
            param.addProperty("optype", 3);
            param.addProperty("tag", 1);
            param.addProperty("userinfo", 0);
            param.addProperty("pic_dpi", 300);
            JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                    "music.srfDissInfo.aiDissInfo", "uniform_get_Dissinfo", param, false);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            List<SongInfo> songs = parseSongs(data, "songlist");
            NanaMusicPlayer.LOGGER.info("[api] daily songs: code={} songs={}",
                    req0.has("code") ? req0.get("code").getAsInt() : -1, songs.size());
            return songs;
        }).exceptionally(error -> {
            NanaMusicPlayer.LOGGER.warn("[music] daily songs failed: {}", error.getMessage());
            return List.of();
        });
    }

    @Override
    public CompletableFuture<Boolean> likeSong(String songMid) {
        return editPlaylistSong("AddSonglist", songMid, 201);
    }

    @Override
    public CompletableFuture<Boolean> unlikeSong(String songMid) {
        return editPlaylistSong("DelSonglist", songMid, 201);
    }

    /** 直连歌单写接口（AddSonglist / DelSonglist）；成功看 {@code data.retCode == 0}。 */
    private CompletableFuture<Boolean> editPlaylistSong(String method, String songMid, int dirid) {
        return songRef(songMid).thenCompose(ref -> {
            if (ref[0] <= 0) {
                NanaMusicPlayer.LOGGER.warn("[music] {} skipped: no numeric id for {}",
                        method, songMid);
                return CompletableFuture.completedFuture(Boolean.FALSE);
            }
            return CompletableFuture.supplyAsync(() -> {
                JsonObject param = new JsonObject();
                param.addProperty("dirId", dirid);
                param.addProperty("tid", 0);
                param.addProperty("bFmtUtf8", true);
                JsonArray songInfos = new JsonArray();
                JsonObject songInfo = new JsonObject();
                songInfo.addProperty("songId", ref[0]);
                songInfo.addProperty("songType", songlistWriteType((int) ref[1]));
                songInfos.add(songInfo);
                param.add("v_songInfo", songInfos);
                JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                        "music.musicasset.PlaylistDetailWrite", method, param, false);
                JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
                int retCode = num(data, "retCode");
                NanaMusicPlayer.LOGGER.info("[api] {} mid={} dirid={} retCode={}",
                        method, songMid, dirid, retCode);
                return retCode == 0;
            });
        }).exceptionally(error -> {
            NanaMusicPlayer.LOGGER.warn("[music] {} failed for {} (dirid={}): {}",
                    method, songMid, dirid, error.getMessage());
            return Boolean.FALSE;
        });
    }

    /** 读取接口的 Song.type → 歌单写接口的 songType（移植自 Python 版）。 */
    private static int songlistWriteType(int type) {
        if (type == 0 || type == 1) {
            return 0;
        }
        if (type == 5 || type == 111 || type == 112 || type == 113) {
            return type;
        }
        return 1;
    }

    /** 歌曲数字 id 与类型（写歌单接口需要）。优先用解析歌曲时缓存的值。 */
    private CompletableFuture<long[]> songRef(String songMid) {
        Long id = SONG_IDS.get(songMid);
        Integer type = SONG_TYPES.get(songMid);
        if (id != null && type != null) {
            return CompletableFuture.completedFuture(new long[]{id, type});
        }
        return CompletableFuture.supplyAsync(() -> {
            JsonObject param = new JsonObject();
            param.addProperty("song_mid", songMid);
            JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                    "music.pf_song_detail_svr", "get_song_detail_yqq", param, false);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            JsonObject track = obj(data, "track_info");
            if (track == null) {
                track = obj(data, "track");
            }
            long songId = 0L;
            int songType = 0;
            if (track != null) {
                try {
                    songId = track.has("id") ? track.get("id").getAsLong() : 0L;
                } catch (Exception ignored) {
                    // id 是可选的
                }
                try {
                    songType = track.has("type") ? track.get("type").getAsInt() : 0;
                } catch (Exception ignored) {
                    // type 是可选的
                }
            }
            if (songId > 0) {
                SONG_IDS.put(songMid, songId);
                SONG_TYPES.put(songMid, songType);
            }
            return new long[]{songId, songType};
        });
    }

    /**
     * 在 {@code thenApply} 中抛出的异常到达 {@code exceptionally} 时会被包进
     * {@code CompletionException}，因此每次 {@code instanceof ApiException} 判断
     * 都必须先剥掉这层包装（否则重试和登录失败检测会悄悄失效）。
     */
    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof java.util.concurrent.CompletionException
                || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    /** 只有 {@code code >= 400} 的 {@link ApiException} 值得重试；普通业务码不重试。 */
    private static boolean retryable(Throwable error) {
        return unwrap(error) instanceof ApiException api && api.code() >= 400;
    }

    /** 将 JSON 成员读取为文本（数字也按文本处理）；缺失或为 null 时返回 ""。 */
    private static String str(JsonObject object, String key) {
        if (object == null || !object.has(key)) {
            return "";
        }
        JsonElement element = object.get(key);
        return element.isJsonNull() ? "" : element.getAsString();
    }

    private static int num(JsonObject object, String key) {
        try {
            return object != null && object.has(key) ? object.get(key).getAsInt() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static JsonObject obj(JsonObject object, String key) {
        return object != null && object.has(key) && object.get(key).isJsonObject()
                ? object.getAsJsonObject(key) : null;
    }

    private static JsonArray arr(JsonObject object, String key) {
        return object != null && object.has(key) && object.get(key).isJsonArray()
                ? object.getAsJsonArray(key) : null;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    // ---- 登录 --------------------------------------------------------------

    /** 生成的二维码可复用的时长（QQ 约 2 分钟后会使其失效）。 */
    private static final long QR_TTL_MS = 100_000L;
    /** {@link #qrIdentifier} 对应的 data URL，便于再次显示仍有效的二维码。 */
    private volatile String lastQrImage = "";
    /** {@link #qrIdentifier} 的生成时间。 */
    private volatile long qrCreatedAt;

    @Override
    public CompletableFuture<String> refreshQrImage() {
        qrIdentifier = null;
        completedQr = null;
        lastQrImage = "";
        qrCreatedAt = 0L;
        qrScanned = false;
        lastQrEvent = -1;
        lastLoginError = "";
        pendingCredential = null;
        return fetchQrImage();
    }

    public CompletableFuture<String> fetchQrImage() {
        // 复用仍然有效的二维码。过去重建界面（或关闭再打开登录卡片）会悄悄生成
        // 新的 identifier，导致用户已经扫过的码永远无法完成，表现为“必须扫两次”。
        String existing = qrIdentifier;
        if (existing != null && !existing.isBlank() && !lastQrImage.isBlank()
                && System.currentTimeMillis() - qrCreatedAt < QR_TTL_MS) {
            return CompletableFuture.completedFuture(lastQrImage);
        }
        qrScanned = false;
        lastQrEvent = -1;
        lastLoginError = "";
        pendingCredential = null;
        completedQr = null;
        return CompletableFuture.supplyAsync(() -> {
            try {
                com.nana.musicplayer.api.QqLogin.Qr qr = com.nana.musicplayer.api.QqLogin.qr();
                qrIdentifier = qr.identifier();
                qrCreatedAt = System.currentTimeMillis();
                lastQrImage = qr.dataUrl();
                NanaMusicPlayer.LOGGER.info("[api] qr code fetched (qrsigLen={})",
                        qr.identifier().length());
                return lastQrImage;
            } catch (Exception error) {
                throw new RuntimeException("QR image failed: " + error.getMessage(), error);
            }
        });
    }

    /** 丢弃当前二维码会话，使下次 {@link #fetchQrImage()} 生成新码。 */
    public void invalidateQr() {
        qrIdentifier = null;
        completedQr = null;
        lastQrImage = "";
        qrCreatedAt = 0L;
        lastLoginError = "";
        qrScanned = false;
        lastQrEvent = -1;
    }

    @Override
    public CompletableFuture<LoginState> pollLogin() {
        String identifier = qrIdentifier;
        if (identifier == null || identifier.isBlank()) {
            // 还没有二维码会话——刚点击二维码刷新后、新码仍在生成时会出现。
            // 这不是失败。
            return CompletableFuture.completedFuture(LoginState.PENDING);
        }
        if (pendingCredential != null && identifier.equals(completedQr)) {
            // 这个二维码已经登录过。再次认证会在手机上触发另一条“已登录”通知
            // （过去会出现 4-6 次重复弹窗）。
            return CompletableFuture.completedFuture(LoginState.SUCCESS);
        }
        if (!polling.compareAndSet(false, true)) {
            // 仍有轮询请求在进行中；不要再启动第二个（原因同上）。
            return CompletableFuture.completedFuture(LoginState.PENDING);
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                com.nana.musicplayer.api.QqLogin.Poll result =
                        com.nana.musicplayer.api.QqLogin.poll(identifier);
                if (!identifier.equals(qrIdentifier)) {
                    // 请求进行期间，这个二维码已被更新的二维码替换。
                    return LoginState.PENDING;
                }
                return switch (result.event()) {
                    case DONE -> {
                        if (result.credential() != null) {
                            pendingCredential = result.credential();
                            completedQr = identifier;
                            NanaMusicPlayer.LOGGER.info("[music] QR login authorized (uin={})",
                                    firstNonBlank(str(result.credential(), "musicid"),
                                            str(result.credential(), "str_musicid")));
                        }
                        yield LoginState.SUCCESS;
                    }
                    case CONF -> {
                        qrScanned = true;
                        yield LoginState.SCANNED;
                    }
                    case TIMEOUT, REFUSE -> LoginState.EXPIRED;
                    case SCAN -> LoginState.PENDING;
                    default -> LoginState.PENDING;
                };
            } catch (Exception error) {
                Throwable cause = unwrap(error);
                boolean transport = cause instanceof java.io.IOException
                        || cause instanceof java.net.http.HttpTimeoutException;
                if (transport) {
                    // 网络抖动交给下一次轮询重试，而不是结束登录卡片。
                    NanaMusicPlayer.LOGGER.warn("[music] QR status check failed: {}",
                            cause.getMessage());
                    return LoginState.PENDING;
                }
                lastLoginError = cause.getMessage() == null ? "" : cause.getMessage();
                NanaMusicPlayer.LOGGER.warn("[music] QR login failed: {}", lastLoginError);
                return LoginState.FAILED;
            } finally {
                polling.set(false);
            }
        });
    }

    /** 保存已完成的二维码登录返回的凭证；成功时返回 true。 */
    public CompletableFuture<Boolean> completeLogin() {
        JsonObject credential = pendingCredential;
        if (credential == null) {
            return CompletableFuture.completedFuture(false);
        }
        String uin = str(credential, "musicid");
        if (uin.isBlank()) {
            uin = str(credential, "str_musicid");
        }
        String musickey = str(credential, "musickey");
        if (uin.isBlank() || musickey.isBlank()) {
            NanaMusicPlayer.LOGGER.warn("[music] QR login credential incomplete: uin={} keyLen={}",
                    uin, musickey.length());
            return CompletableFuture.completedFuture(false);
        }
        String openid = str(credential, "openid");
        String accessToken = str(credential, "access_token");
        String refreshToken = str(credential, "refresh_token");
        String refreshKey = str(credential, "refresh_key");
        LoginStore.save(uin, musickey, accessToken, openid, refreshToken, refreshKey,
                firstNonBlank(str(credential, "encryptUin"), str(credential, "encrypt_uin")));
        com.nana.musicplayer.config.MusicPlayerConfig.setQqUin(uin);
        pendingCredential = null;
        // 二维码会话已被消费：丢弃它，使下一次登录获取新码。
        qrIdentifier = null;
        lastQrImage = "";
        qrCreatedAt = 0L;
        NanaMusicPlayer.LOGGER.info("[music] QR login stored: uin={} keyLen={} openid={}",
                uin, musickey.length(), !openid.isBlank());
        // 凭证刚由 QQ 音乐签发，天然有效；
        // 在这里探测服务只会增加延迟（还可能与会话竞争）。
        return CompletableFuture.completedFuture(true);
    }

    /** 使用从浏览器复制的 Cookie 登录（uin + musickey / qm_keyst / qqmusic_key 等）。 */
    @Override
    public CompletableFuture<Boolean> loginWithCookie(String rawCookie) {
        if (rawCookie == null || rawCookie.isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        String cookie = rawCookie.trim();
        String uin = firstNonBlank(cookieParam(cookie, "musicid"), cookieParam(cookie, "uin"),
                cookieParam(cookie, "str_musicid"));
        String key = firstNonBlank(cookieParam(cookie, "musickey"), cookieParam(cookie, "qm_keyst"),
                cookieParam(cookie, "qqmusic_key"));
        NanaMusicPlayer.LOGGER.info("[music] cookie login input: len={} uin={} keyLen={}",
                cookie.length(), uin, key.length());
        if (uin.isEmpty() || key.isEmpty()) {
            NanaMusicPlayer.LOGGER.warn("[music] cookie login rejected: uin={} keyFound={}",
                    uin, !key.isEmpty());
            return CompletableFuture.completedFuture(false);
        }
        uin = uin.replaceAll("^o", "").replaceAll("^0+(?=\\d)", "");
        LoginStore.save(uin, key, cookieParam(cookie, "access_token"),
                cookieParam(cookie, "openid"), cookieParam(cookie, "refresh_token"),
                cookieParam(cookie, "refresh_key"),
                firstNonBlank(cookieParam(cookie, "encrypt_uin"),
                        cookieParam(cookie, "encryptUin")));
        com.nana.musicplayer.config.MusicPlayerConfig.setQqUin(uin);
        String finalUin = uin;
        return checkLoginValid().thenApply(valid -> {
            NanaMusicPlayer.LOGGER.info("[music] cookie login result: uin={} valid={}", finalUin, valid);
            return valid;
        });
    }

    /** 用已保存的 refresh token 续期 musickey（保持登录有效）。 */
    @Override
    public CompletableFuture<Boolean> refreshLogin() {
        LoginStore.Data saved = LoginStore.load();
        if (saved == null || saved.musickey() == null || saved.musickey().isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                JsonObject data = com.nana.musicplayer.api.QqLogin.refresh(
                        saved.uin(), saved.musickey(), saved.openid(), saved.accessToken(),
                        saved.refreshToken(), saved.refreshKey());
                String musickey = str(data, "musickey");
                if (musickey.isBlank()) {
                    return Boolean.FALSE;
                }
                String uin = firstNonBlank(str(data, "musicid"), saved.uin());
                LoginStore.save(uin, musickey,
                        firstNonBlank(str(data, "access_token"), saved.accessToken()),
                        firstNonBlank(str(data, "openid"), saved.openid()),
                        firstNonBlank(str(data, "refresh_token"), saved.refreshToken()),
                        firstNonBlank(str(data, "refresh_key"), saved.refreshKey()),
                        firstNonBlank(str(data, "encryptUin"), saved.encryptUin()));
                NanaMusicPlayer.LOGGER.info("[music] musickey renewed for {}", uin);
                return Boolean.TRUE;
            } catch (Exception error) {
                NanaMusicPlayer.LOGGER.info("[music] refresh failed: {}", error.getMessage());
                return Boolean.FALSE;
            }
        });
    }

    /** 清除已保存的凭证（退出登录）。 */
    public CompletableFuture<Boolean> clearApiCookie() {
        LoginStore.clear();
        qrIdentifier = null;
        lastQrImage = "";
        qrCreatedAt = 0L;
        pendingCredential = null;
        return CompletableFuture.completedFuture(true);
    }

    /** 已保存登录的 QQ 号（未登录时为 ""）。 */
    public String loggedInUin() {
        LoginStore.Data saved = LoginStore.load();
        return saved == null || saved.uin() == null ? "" : saved.uin();
    }

    @Override
    public CompletableFuture<Boolean> checkLoggedIn() {
        LoginStore.Data saved = LoginStore.load();
        return CompletableFuture.completedFuture(saved != null
                && saved.uin() != null && !saved.uin().isBlank()
                && saved.musickey() != null && !saved.musickey().isBlank());
    }

    @Override
    public CompletableFuture<Boolean> checkLoginValid() {
        LoginStore.Data saved = LoginStore.load();
        if (saved == null || saved.musickey() == null || saved.musickey().isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        // 直连 GetLoginUserInfo：业务码 0 表示凭证有效。网络错误按“仍有效”处理，
        // 避免上游抖动把用户登出。
        return CompletableFuture.supplyAsync(() -> {
            try {
                boolean valid = com.nana.musicplayer.api.QqLogin.checkValid();
                if (valid) {
                    noteAuthSuccess();
                }
                NanaMusicPlayer.LOGGER.info("[music] credential check: valid={}", valid);
                return valid;
            } catch (Exception error) {
                NanaMusicPlayer.LOGGER.info("[music] credential check failed (kept): {}",
                        error.getMessage());
                return Boolean.TRUE;
            }
        });
    }

    /** 从多种常见格式的粘贴 Cookie 中读取某个 Cookie 值。 */
    private static String cookieParam(String cookie, String name) {
        String quoted = java.util.regex.Pattern.quote(name);
        // 1) 标准 "a=b; c=d" 格式
        var standard = java.util.regex.Pattern
                .compile("(?:^|[;&])\\s*" + quoted + "\\s*=\\s*([^;&\\s]+)")
                .matcher(cookie);
        if (standard.find()) {
            return standard.group(1).trim();
        }
        // 2) DevTools 表格复制：每行 "name<TAB>value"
        var table = java.util.regex.Pattern
                .compile("(?:^|\\n)\\s*" + quoted + "\\s*[\\t=|]\\s*([^\\s;|]+)")
                .matcher(cookie);
        if (table.find()) {
            return table.group(1).trim();
        }
        // 3) JSON 对象
        var json = java.util.regex.Pattern
                .compile("\"" + quoted + "\"\\s*:\\s*\"?([^\"\\s,}]+)")
                .matcher(cookie);
        if (json.find()) {
            return json.group(1).trim();
        }
        return "";
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    // ---- 账号 --------------------------------------------------------------

    @Override
    public CompletableFuture<String> fetchNickname() {
        String uin = accountUin();
        if (uin.isBlank()) {
            return CompletableFuture.completedFuture("");
        }
        // 纯 Java 直连 GetHomepageHeader：昵称在 data.Info.BaseInfo.Name（大写字段）。
        return CompletableFuture.supplyAsync(() -> {
            JsonObject param = new JsonObject();
            param.addProperty("uin", uin);
            param.addProperty("IsQueryTabDetail", 1);
            JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                    "music.UnifiedHomepage.UnifiedHomepageSrv", "GetHomepageHeader", param, false);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            JsonObject info = obj(data, "Info");
            JsonObject base = info == null ? null : obj(info, "BaseInfo");
            if (base == null) {
                base = obj(data, "base_info");   // 旧结构兜底
            }
            String name = base == null ? "" : firstNonBlank(str(base, "Name"), str(base, "name"));
            NanaMusicPlayer.LOGGER.info("[api] nickname: '{}'", name);
            return name;
        }).exceptionally(error -> "");
    }

    @Override
    public CompletableFuture<String> checkVipKind() {
        // 纯 Java 直连 vip_login_base。
        return CompletableFuture.supplyAsync(() -> {
            JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                    "VipLogin.VipLoginInter", "vip_login_base", new JsonObject(), false);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            JsonObject identity = obj(data, "identity");
            String kind = "";
            if (num(data, "svip") > 0) {
                kind = "svip";
            } else if (num(data, "star") > 0) {
                kind = "star";
            } else if (identity != null && num(identity, "vip") > 0) {
                kind = "vip";
            }
            int code = num(req0, "code");
            String message = req0.has("msg") ? req0.get("msg").getAsString() : "";
            NanaMusicPlayer.LOGGER.info("[music] vip probe: {} (code={}, msg={})",
                    kind.isEmpty() ? "none" : kind, code, message);
            return kind;
        }).exceptionally(error -> "");
    }

    @Override
    public CompletableFuture<Boolean> checkVip() {
        return checkVipKind().thenApply(kind -> !kind.isEmpty());
    }

    /** 账号的 QQ 号：优先读配置，其次读已保存的登录。 */
    private static String accountUin() {
        String uin = com.nana.musicplayer.config.MusicPlayerConfig.qqUin();
        if (uin == null || uin.isBlank()) {
            LoginStore.Data saved = LoginStore.load();
            uin = saved == null || saved.uin() == null ? "" : saved.uin();
        }
        return uin == null ? "" : uin.trim();
    }

    // ---- 歌单 --------------------------------------------------------------

    /** 共享的进行中“已创建歌单”请求（见 {@link #fetchCreatedPlaylists()}）。 */
    private volatile CompletableFuture<List<PlaylistInfo>> createdInFlight;

    @Override
    public CompletableFuture<List<PlaylistInfo>> fetchPlaylists() {
        // 纯 Java 直连：自建（GetPlaylistByUin）+ 收藏（CgiGetPlaylistFavInfo）。
        return fetchCreatedPlaylists().thenCombine(fetchFavPlaylists(), (created, fav) -> {
            List<PlaylistInfo> result = new ArrayList<>(created.size() + fav.size());
            result.addAll(created);
            result.addAll(fav);
            return result;
        });
    }

    /** 收藏的外部歌单：直连 CgiGetPlaylistFavInfo（需要登录时保存的 encrypt_uin）。 */
    private CompletableFuture<List<PlaylistInfo>> fetchFavPlaylists() {
        LoginStore.Data saved = LoginStore.load();
        String euin = saved == null ? "" : saved.encryptUin();
        if (euin == null || euin.isBlank()) {
            return CompletableFuture.completedFuture(List.of());
        }
        return CompletableFuture.supplyAsync(() -> {
            JsonObject param = new JsonObject();
            param.addProperty("uin", euin);
            param.addProperty("offset", 0);
            param.addProperty("size", 500);
            JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                    "music.musicasset.PlaylistFavRead", "CgiGetPlaylistFavInfo", param, false);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            JsonArray list = arr(data, "v_list");
            List<PlaylistInfo> result = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            if (list != null) {
                for (JsonElement element : list) {
                    if (!element.isJsonObject()) {
                        continue;
                    }
                    PlaylistInfo info = toFavPlaylist(element.getAsJsonObject());
                    if (info != null && seen.add(info.id())) {
                        result.add(info);
                    }
                }
            }
            NanaMusicPlayer.LOGGER.info("[api] fav playlists: {}", result.size());
            return result;
        }).exceptionally(error -> {
            NanaMusicPlayer.LOGGER.info("[music] fav playlists unavailable: {}", error.getMessage());
            return List.of();
        });
    }

    /** {@code v_list} 元素 → {@link PlaylistInfo}（收藏歌单不可编辑，id 就是 disstid）。 */
    private static PlaylistInfo toFavPlaylist(JsonObject item) {
        String id = firstNonBlank(str(item, "tid"), str(item, "dissid"), str(item, "id"));
        String title = firstNonBlank(str(item, "title"), str(item, "dissname"),
                str(item, "dirName"), str(item, "name"));
        if (id.isBlank() || title.isBlank()) {
            return null;
        }
        String cover = firstNonBlank(str(item, "picurl"), str(item, "picUrl"),
                str(item, "cover"), str(item, "logo"),
                str(item, "bigpicUrl"), str(item, "albumPicUrl"));
        int count = item.has("songnum") ? num(item, "songnum")
                : item.has("songNum") ? num(item, "songNum") : num(item, "song_cnt");
        return new PlaylistInfo(id, title, str(item, "desc"), count, cover);
    }

    /**
     * 账号创建的歌单。{@code dirId} 是增删歌曲用的 id，{@code tid} 是加载详情的 disstid。
     *
     * <p>同一时刻只共享一个进行中的请求：登录/启动后 {@code playlists()} 和
     * {@code createdPlaylists()} 都会立即调用，过去会因此重复命中 CGI。</p>
     */
    @Override
    public CompletableFuture<List<PlaylistInfo>> fetchCreatedPlaylists() {
        String uin = accountUin();
        if (uin.isBlank()) {
            return CompletableFuture.completedFuture(List.of());
        }
        CompletableFuture<List<PlaylistInfo>> existing = createdInFlight;
        if (existing != null && !existing.isDone()) {
            return existing;
        }
        synchronized (this) {
            existing = createdInFlight;
            if (existing != null && !existing.isDone()) {
                return existing;
            }
            CompletableFuture<List<PlaylistInfo>> request = CompletableFuture.supplyAsync(() -> {
                JsonObject param = new JsonObject();
                param.addProperty("uin", uin);
                JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                        "music.musicasset.PlaylistBaseRead", "GetPlaylistByUin", param, false);
                JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
                JsonArray playlists = arr(data, "v_playlist");
                List<PlaylistInfo> result = new ArrayList<>();
                Set<String> seen = new LinkedHashSet<>();
                if (playlists != null) {
                    for (JsonElement element : playlists) {
                        if (!element.isJsonObject()) {
                            continue;
                        }
                        PlaylistInfo info = toCreatedPlaylist(element.getAsJsonObject());
                        if (info != null && seen.add(info.id())) {
                            result.add(info);
                        }
                    }
                }
                NanaMusicPlayer.LOGGER.info("[api] created playlists: {} (uin={})",
                        result.size(), uin);
                return result;
            }).exceptionally(error -> {
                NanaMusicPlayer.LOGGER.warn("[music] created playlists failed: {}",
                        error.getMessage());
                return List.of();
            });
            createdInFlight = request;
            return request;
        }
    }

    /** {@code v_playlist} 元素 → {@link PlaylistInfo}（兼容上游的 camelCase / snake_case）。 */
    private static PlaylistInfo toCreatedPlaylist(JsonObject item) {
        String dirid = firstNonBlank(str(item, "dirId"), str(item, "dirid"));
        String title = firstNonBlank(str(item, "dirName"), str(item, "title"));
        // dirId 201 是「我喜欢」，侧栏有独立入口，不放在自建歌单里。
        if (dirid.isBlank() || "0".equals(dirid) || "201".equals(dirid) || title.isBlank()) {
            return null;
        }
        String tid = firstNonBlank(str(item, "tid"), str(item, "id"), str(item, "dissid"));
        String cover = firstNonBlank(str(item, "picUrl"), str(item, "picurl"),
                str(item, "bigpicUrl"), str(item, "bigpic_url"),
                str(item, "albumPicUrl"), str(item, "album_pic_url"));
        int count = item.has("songNum") ? num(item, "songNum") : num(item, "songnum");
        return new PlaylistInfo(dirid, title, str(item, "desc"), count, cover,
                tid.isBlank() ? dirid : tid);
    }

    @Override
    public CompletableFuture<List<SongInfo>> fetchSongs(String playlistId) {
        if (playlistId == null || playlistId.isBlank()) {
            return CompletableFuture.completedFuture(List.of());
        }
        return fetchSonglistDetail(playlistId);
    }

    /** 按 disstid 加载任意公开歌单（例如 211111 =「百万收藏」）。 */
    @Override
    public CompletableFuture<List<SongInfo>> fetchPlaylistSongs(String disstid) {
        if (disstid == null || disstid.isBlank()) {
            return CompletableFuture.completedFuture(List.of());
        }
        return fetchSonglistDetail(disstid);
    }

    /** 分页拉取歌单详情：把每一页合并为一个列表（底层调用 CgiGetDiss，每页 500 首）。 */
    private CompletableFuture<List<SongInfo>> fetchSonglistDetail(String id) {
        List<SongInfo> all = new ArrayList<>();
        return fetchDetailPage(id, 1, all);
    }

    /**
     * 只取歌单详情的一页。搜索详情仍会把页拉完用于展示，但队列来源可以按页继续补歌，
     * 这样超长歌单（或以后改成按页展示时）不会在已加载末尾直接回到第一首。
     */
    @Override
    public CompletableFuture<List<SongInfo>> fetchPlaylistSongsPage(String disstid, int pageNo) {
        if (disstid == null || disstid.isBlank()) {
            return CompletableFuture.completedFuture(List.of());
        }
        int page = Math.max(1, pageNo);
        return CompletableFuture.supplyAsync(() -> fetchDetailPageOnce(disstid, page).songs());
    }

    private record PlaylistPage(List<SongInfo> songs, boolean hasMore, int total) {
    }

    private PlaylistPage fetchDetailPageOnce(String id, int page) {
        // 纯 Java 直连 CgiGetDiss：每页 500 首。
        JsonObject param = new JsonObject();
        // disstid 必须是数字：传字符串会得到 10004（实测 9651269557 数字=ok，字符串=10004）。
        try {
            param.addProperty("disstid", Long.parseLong(id));
        } catch (NumberFormatException e) {
            param.addProperty("disstid", id);
        }
        param.addProperty("dirid", 0);
        param.addProperty("tag", true);
        param.addProperty("song_begin", (page - 1) * 500);
        param.addProperty("song_num", 500);
        param.addProperty("userinfo", true);
        param.addProperty("orderlist", true);
        param.addProperty("onlysonglist", false);
        JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                "music.srfDissInfo.DissInfo", "CgiGetDiss", param, false);
        JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
        List<SongInfo> songs = parseSongs(data, "songlist");
        int total = num(data, "total_song_num");
        boolean hasMore = num(data, "hasmore") != 0;
        NanaMusicPlayer.LOGGER.info("[api] songlist id={} page={} code={} songs={} total={} hasMore={}",
                id, page, req0.has("code") ? req0.get("code").getAsInt() : -1,
                songs.size(), total, hasMore);
        return new PlaylistPage(List.copyOf(songs), hasMore, total);
    }

    private CompletableFuture<List<SongInfo>> fetchDetailPage(String id, int page, List<SongInfo> all) {
        return CompletableFuture.supplyAsync(() -> {
            PlaylistPage pageData = fetchDetailPageOnce(id, page);
            all.addAll(pageData.songs());
            boolean done = !pageData.hasMore() || all.size() >= pageData.total()
                    || page >= MAX_PAGES || pageData.songs().isEmpty();
            if (done) {
                return List.copyOf(all);
            }
            return fetchDetailPage(id, page + 1, all).join();
        });
    }

    /** 加载「我喜欢」（账号的收藏歌曲，dirid 201）。 */
    @Override
    public CompletableFuture<List<SongInfo>> fetchLikeSongs() {
        if (accountUin().isBlank()) {
            return CompletableFuture.completedFuture(List.of());
        }
        // 纯 Java 直连 CgiGetDiss(dirid=201)：与歌单详情同一个接口，只是 disstid=0。
        return CompletableFuture.supplyAsync(() -> {
            List<SongInfo> all = new ArrayList<>();
            for (int page = 1; page <= MAX_PAGES; page++) {
                JsonObject param = new JsonObject();
                param.addProperty("disstid", 0);
                param.addProperty("dirid", 201);
                param.addProperty("tag", true);
                param.addProperty("song_begin", (page - 1) * PAGE_SIZE);
                param.addProperty("song_num", PAGE_SIZE);
                param.addProperty("userinfo", true);
                param.addProperty("orderlist", true);
                JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                        "music.srfDissInfo.DissInfo", "CgiGetDiss", param, false);
                JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
                List<SongInfo> songs = parseSongs(data, "songlist");
                all.addAll(songs);
                int total = num(data, "total_song_num");
                boolean hasMore = num(data, "hasmore") != 0;
                NanaMusicPlayer.LOGGER.info("[api] fav songs page={} code={} songs={} total={}",
                        page, req0.has("code") ? req0.get("code").getAsInt() : -1,
                        all.size(), total);
                if (!hasMore || all.size() >= total || songs.isEmpty()) {
                    break;
                }
            }
            return List.copyOf(all);
        });
    }

    // ---- 搜索 --------------------------------------------------------------

    @Override
    public CompletableFuture<List<SongInfo>> fetchSearch(String keyword) {
        return fetchSearch(keyword, 1);
    }

    @Override
    public CompletableFuture<List<SongInfo>> fetchSearch(String keyword, int pageNo) {
        // 纯 Java 直连 QQ 音乐：general_search 的 song 分类，每页约 10 条。
        int page = Math.max(1, pageNo);
        return CompletableFuture.supplyAsync(() -> {
            JsonObject param = new JsonObject();
            param.addProperty("searchid", com.nana.musicplayer.api.QQMusicClient.newSearchId());
            param.addProperty("search_type", 100);
            param.addProperty("page_num", 10);
            param.addProperty("query", keyword);
            param.addProperty("page_id", page);
            param.addProperty("highlight", true);
            param.addProperty("grp", true);
            JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                    "music.adaptor.SearchAdaptor", "do_search_v2", param, true);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            // 直连返回的是原始结构：data.body.item_song（Python 模型把它映射成 data.song）。
            JsonObject body = obj(data, "body");
            List<SongInfo> songs = new ArrayList<>();
            JsonArray list = arr(obj(body, "item_song"), "items");
            com.nana.musicplayer.NanaMusicPlayer.LOGGER.info(
                    "[api] search req_code={} items={}",
                    req0.has("code") ? req0.get("code").getAsInt() : -1,
                    list == null ? 0 : list.size());
            if (list != null) {
                for (JsonElement element : list) {
                    if (!element.isJsonObject()) {
                        continue;
                    }
                    SongInfo song = toSong(element.getAsJsonObject());
                    if (!song.mid().isBlank()) {
                        songs.add(song);
                    }
                }
            }
            return songs;
        });
    }

    private PlaylistInfo toPlaylistInfo(JsonObject item) {
        // 直连 general_search 的歌单项字段是 dissid/dissname/picurl（不是模型里的 id/title）。
        String id = firstNonBlank(str(item, "id"), str(item, "tid"), str(item, "dissid"));
        String title = stripHtml(firstNonBlank(str(item, "title"), str(item, "dissname"),
                str(item, "dirName"), str(item, "name")));
        if (id.isBlank() || title.isBlank()) {
            return null;
        }
        String cover = firstNonBlank(str(item, "picurl"), str(item, "picUrl"),
                str(item, "cover"), str(item, "logo"));
        int count = item.has("songnum") ? num(item, "songnum")
                : item.has("songNum") ? num(item, "songNum") : num(item, "song_cnt");
        return new PlaylistInfo(id, title, str(item, "desc"), count, cover);
    }

    private AlbumInfo toAlbumInfo(JsonObject item) {
        // 直连字段：albumMid/albumName（大小写不一）；旧接口是 mid/name。
        String mid = firstNonBlank(str(item, "mid"), str(item, "albumMid"),
                str(item, "albummid"), str(item, "albumMID"));
        String name = stripHtml(firstNonBlank(str(item, "name"), str(item, "albumName"),
                str(item, "title")));
        if (mid.isBlank() || name.isBlank()) {
            return null;
        }
        StringBuilder artist = new StringBuilder();
        JsonArray singers = arr(item, "singer_list");
        if (singers != null) {
            for (JsonElement s : singers) {
                if (!s.isJsonObject()) {
                    continue;
                }
                String singerName = stripHtml(str(s.getAsJsonObject(), "name"));
                if (singerName.isBlank()) {
                    continue;
                }
                if (artist.length() > 0) {
                    artist.append(" / ");
                }
                artist.append(singerName);
            }
        }
        String cover = firstNonBlank(str(item, "pic"), str(item, "pic_url"),
                str(item, "cover"), str(item, "logo"));
        // 上游专辑封面给的是 http://，统一升级成 https，避免部分网络环境拦截 http 导致不显示。
        if (cover.startsWith("http://")) {
            cover = "https://" + cover.substring("http://".length());
        }
        String timePublic = firstNonBlank(str(item, "time_public"),
                str(item, "publish_date"), str(item, "publishDate"));
        return new AlbumInfo(mid, name, artist.toString(), cover, timePublic);
    }

    private SingerInfo toSingerInfo(JsonObject item) {
        // 直连字段：singerMid/singerName；旧接口是 mid/name。
        String mid = firstNonBlank(str(item, "mid"), str(item, "singerMid"),
                str(item, "singerMID"), str(item, "SingerMid"), str(item, "singer_mid"));
        String name = stripHtml(firstNonBlank(str(item, "name"), str(item, "singerName"),
                str(item, "singer_name"), str(item, "title")));
        if (mid.isBlank() || name.isBlank()) {
            return null;
        }
        String pic = firstNonBlank(str(item, "pic"), str(item, "singerPic"), str(item, "pmid"));
        int count = item.has("song_num") ? num(item, "song_num")
                : item.has("songNum") ? num(item, "songNum") : 0;
        return new SingerInfo(mid, name, pic, count);
    }

    /** 类型搜索（DoSearchForQQMusicMobile）：1=歌手、2=专辑、3=歌单，每页 10 条，匿名可用。 */
    private static JsonObject searchByType(String keyword, int searchType, int page) {
        JsonObject param = new JsonObject();
        param.addProperty("searchid", com.nana.musicplayer.api.QQMusicClient.newSearchId());
        param.addProperty("query", keyword);
        param.addProperty("search_type", searchType);
        param.addProperty("num_per_page", 10);
        param.addProperty("page_num", page);
        param.addProperty("highlight", true);
        param.addProperty("grp", true);
        param.add("selectors", new JsonObject());
        param.add("vec_selectors", new JsonArray());
        JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                "music.search.SearchCgiService", "DoSearchForQQMusicMobile", param, true);
        return req0.has("data") ? req0.getAsJsonObject("data") : req0;
    }

    /** 分类结果数组：{@code body.<key>} 可能是数组，也可能包在 list / items 里。 */
    private static JsonArray categoryItems(JsonObject data, String key) {
        JsonObject body = obj(data, "body");
        if (body == null) {
            return new JsonArray();
        }
        JsonElement node = body.get(key);
        if (node == null) {
            return new JsonArray();
        }
        if (node.isJsonArray()) {
            return node.getAsJsonArray();
        }
        if (node.isJsonObject()) {
            JsonObject object = node.getAsJsonObject();
            if (object.has("list") && object.get("list").isJsonArray()) {
                return object.getAsJsonArray("list");
            }
            if (object.has("items") && object.get("items").isJsonArray()) {
                return object.getAsJsonArray("items");
            }
        }
        return new JsonArray();
    }

    @Override
    public CompletableFuture<List<PlaylistInfo>> fetchSearchPlaylists(String keyword, int pageNo) {
        int page = Math.max(1, pageNo);
        return CompletableFuture.supplyAsync(() -> {
            JsonObject data = searchByType(keyword, 3, page);
            List<PlaylistInfo> playlists = new ArrayList<>();
            for (JsonElement element : categoryItems(data, "item_songlist")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                PlaylistInfo info = toPlaylistInfo(element.getAsJsonObject());
                if (info != null) {
                    playlists.add(info);
                }
            }
            NanaMusicPlayer.LOGGER.info("[api] search playlists page={} items={}",
                    page, playlists.size());
            return playlists;
        });
    }

    @Override
    public CompletableFuture<List<AlbumInfo>> fetchSearchAlbums(String keyword, int pageNo) {
        int page = Math.max(1, pageNo);
        return CompletableFuture.supplyAsync(() -> {
            JsonObject data = searchByType(keyword, 2, page);
            List<AlbumInfo> albums = new ArrayList<>();
            for (JsonElement element : categoryItems(data, "item_album")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                AlbumInfo info = toAlbumInfo(element.getAsJsonObject());
                if (info != null) {
                    albums.add(info);
                }
            }
            NanaMusicPlayer.LOGGER.info("[api] search albums page={} items={}",
                    page, albums.size());
            return albums;
        });
    }

    @Override
    public CompletableFuture<List<SingerInfo>> fetchSearchSingers(String keyword, int pageNo) {
        int page = Math.max(1, pageNo);
        return CompletableFuture.supplyAsync(() -> {
            JsonObject data = searchByType(keyword, 1, page);
            List<SingerInfo> singers = new ArrayList<>();
            for (JsonElement element : categoryItems(data, "singer")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                SingerInfo info = toSingerInfo(element.getAsJsonObject());
                if (info != null) {
                    singers.add(info);
                }
            }
            NanaMusicPlayer.LOGGER.info("[api] search singers page={} items={}",
                    page, singers.size());
            return singers;
        });
    }

    @Override
    public CompletableFuture<List<SongInfo>> fetchAlbumSongs(String albumMid, int pageNo) {
        // 纯 Java 直连 GetAlbumSongList：响应在 data.songList。
        int page = Math.max(1, pageNo);
        return CompletableFuture.supplyAsync(() -> {
            JsonObject param = new JsonObject();
            param.addProperty("begin", (page - 1) * 50);
            param.addProperty("num", 50);
            param.addProperty("albumMid", albumMid);
            JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                    "music.musichallAlbum.AlbumSongList", "GetAlbumSongList", param, false);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            return parseSongs(data, "songList");
        });
    }

    @Override
    public CompletableFuture<List<SongInfo>> fetchSingerSongs(String singerMid, int pageNo) {
        return fetchSingerSongs(singerMid, pageNo, 1);
    }

    @Override
    public CompletableFuture<List<SongInfo>> fetchSingerSongs(String singerMid, int pageNo, int order) {
        // 纯 Java 直连 GetSingerSongList：响应在 data.songList。
        int page = Math.max(1, pageNo);
        int ord = order == 0 ? 0 : 1;
        return CompletableFuture.supplyAsync(() -> {
            JsonObject param = new JsonObject();
            param.addProperty("singerMid", singerMid);
            param.addProperty("order", ord);
            param.addProperty("number", 30);
            param.addProperty("begin", (page - 1) * 30);
            JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                    "musichall.song_list_server", "GetSingerSongList", param, false);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            return parseSongs(data, "songList");
        });
    }

    /** 从 {@code data.<key>} 解析歌曲数组（Song 字段，复用 toSong）。 */
    private static List<SongInfo> parseSongs(JsonObject data, String key) {
        List<SongInfo> songs = new ArrayList<>();
        JsonArray list = arr(data, key);
        if (list != null) {
            for (JsonElement element : list) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject item = element.getAsJsonObject();
                // 专辑/歌手的 songList 项是 {songInfo: {...}}，歌单的 songlist 项可能是 Song 本身。
                JsonObject songInfo = obj(item, "songInfo");
                SongInfo song = toSong(songInfo != null ? songInfo : item);
                if (!song.mid().isBlank()) {
                    songs.add(song);
                }
            }
        }
        return songs;
    }

    @Override
    public CompletableFuture<List<SongInfo>> fetchGuessRecommend() {
        // 纯 Java 直连 get_radio_track：响应在 data.tracks。
        return CompletableFuture.supplyAsync(() -> {
            JsonObject param = new JsonObject();
            param.addProperty("id", 99);
            param.addProperty("num", 5);
            param.addProperty("from", 0);
            param.addProperty("scene", 0);
            param.add("song_ids", new JsonArray());
            JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                    "music.radioProxy.MbTrackRadioSvr", "get_radio_track", param, false);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            return parseSongs(data, "tracks");
        });
    }

    // ---- 播放 --------------------------------------------------------------

    @Override
    public CompletableFuture<String> fetchSongUrl(String songMid) {
        return fetchSongUrl(songMid,
                com.nana.musicplayer.config.MusicPlayerConfig.qualityStreamType());
    }

    @Override
    public CompletableFuture<String> fetchSongUrl(String songMid, String type) {
        // 纯 Java 直连 UrlGetVkey：文件名按音质拼，purl 为空即不可播放。
        int fileType = fileTypeId(type);
        return CompletableFuture.supplyAsync(() -> {
            String prefix = switch (fileType) {
                case 12 -> "M800";
                case 7 -> "F000";
                default -> "M500";
            };
            String ext = fileType == 7 ? ".flac" : ".mp3";
            JsonArray filenames = new JsonArray();
            // QQ 音乐 vkey 的文件名格式：{prefix}{media_mid}{ext}；没有 media_mid 时用 mid 两次。
            filenames.add(prefix + songMid + songMid + ext);
            JsonArray mids = new JsonArray();
            mids.add(songMid);
            JsonArray types = new JsonArray();
            types.add(0);
            JsonObject param = new JsonObject();
            param.addProperty("uin", com.nana.musicplayer.api.QQMusicClient.get().musicId());
            param.add("filename", filenames);
            param.addProperty("guid", com.nana.musicplayer.api.QQMusicClient.get().deviceGuid());
            param.add("songmid", mids);
            param.add("songtype", types);
            param.addProperty("ctx", 0);
            JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                    "music.vkey.GetVkey", "UrlGetVkey", param, false);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            // 直连响应的播放信息在 data.midurlinfo[]（不是 data[mid]）。
            JsonArray infos = arr(data, "midurlinfo");
            int lastResult = -1;
            String lastErrtype = "";
            if (infos != null) {
                for (JsonElement element : infos) {
                    if (!element.isJsonObject()) {
                        continue;
                    }
                    JsonObject item = element.getAsJsonObject();
                    if (!songMid.equals(str(item, "songmid"))) {
                        continue;
                    }
                    int result = num(item, "result");
                    String errtype = str(item, "errtype");
                    String purl = str(item, "purl");
                    if (!purl.isBlank()) {
                        return purl.startsWith("http")
                                ? purl : "https://isure.stream.qqmusic.qq.com/" + purl;
                    }
                    lastResult = result;
                    lastErrtype = errtype;
                    NanaMusicPlayer.LOGGER.warn("[api] vkey empty purl mid={} result={} errtype={}",
                            songMid, result, errtype);
                }
            }
            String message = req0.has("msg") ? req0.get("msg").getAsString() : "";
            StringBuilder detail = new StringBuilder("song ").append(songMid)
                    .append(" not playable (result=").append(lastResult);
            if (!lastErrtype.isBlank()) {
                detail.append(", errtype=").append(lastErrtype);
            }
            if (!message.isBlank()) {
                detail.append(", ").append(message);
            }
            detail.append(')');
            // 把业务结果码带给上层，播放失败消息才能区分无权限、设备受限、VKey 失败等原因。
            throw new ApiException(lastResult > 0 ? lastResult : -1, detail.toString());
        });
    }

    /** 下载翻译歌词（LRC）；歌曲没有翻译时返回空字符串。 */
    @Override
    public CompletableFuture<String> fetchLyricTrans(String songMid) {
        return CompletableFuture.supplyAsync(() -> {
            JsonObject data = lyricData(songMid, false, true);
            if (data == null || !data.has("trans")) {
                return "";
            }
            String raw = data.get("trans").getAsString();
            // 0.9.0 的 trans/lyric 是加密的 QRC（hex），需要 3DES + zlib 解密。
            String decrypted = com.nana.musicplayer.api.QrcDecrypt.decrypt(raw);
            NanaMusicPlayer.LOGGER.info("[api] lyric-trans mid={} raw_len={} dec_len={}",
                    songMid, raw.length(), decrypted.length());
            return decrypted.isEmpty() ? raw : decrypted;
        });
    }

    /** 下载逐字歌词（QRC）；歌曲没有歌词时返回空字符串。 */
    @Override
    public CompletableFuture<String> fetchLyricQrc(String songMid) {
        return CompletableFuture.supplyAsync(() -> {
            JsonObject data = lyricData(songMid, true, false);
            if (data == null || !data.has("lyric")) {
                return "";
            }
            String raw = data.get("lyric").getAsString();
            String decrypted = com.nana.musicplayer.api.QrcDecrypt.decrypt(raw);
            NanaMusicPlayer.LOGGER.info("[api] lyric mid={} raw_len={} dec_len={}",
                    songMid, raw.length(), decrypted.length());
            return decrypted.isEmpty() ? raw : decrypted;
        });
    }

    /** 直连 GetPlayLyricInfo，返回 {@code req_0.data}。 */
    private static JsonObject lyricData(String songMid, boolean qrc, boolean trans) {
        JsonObject param = new JsonObject();
        param.addProperty("crypt", 1);
        param.addProperty("lrc_t", 0);
        param.addProperty("qrc", qrc ? 1 : 0);
        param.addProperty("qrc_t", 0);
        param.addProperty("roma", 0);
        param.addProperty("roma_t", 0);
        param.addProperty("trans", trans ? 1 : 0);
        param.addProperty("trans_t", 0);
        param.addProperty("needSingingAnnotations", false);
        param.addProperty("type", 1);
        param.addProperty("songMid", songMid);
        JsonObject req0 = com.nana.musicplayer.api.QQMusicClient.get().cgi(
                "music.musichallSong.PlayLyricInfo", "GetPlayLyricInfo", param, false);
        return req0.has("data") ? req0.getAsJsonObject("data") : req0;
    }

    /** 进行中的可播放性探测，确保同一歌曲的同一音质不会同时请求两次。 */
    private final java.util.concurrent.ConcurrentHashMap<String, CompletableFuture<Boolean>>
            probeInflight = new java.util.concurrent.ConcurrentHashMap<>();

    /** 能在指定音质解析出可播放链接时返回 true。 */
    @Override
    public CompletableFuture<Boolean> probePlayable(String mid, String type) {
        String key = mid + ":" + type;
        CompletableFuture<Boolean> existing = probeInflight.get(key);
        if (existing != null) {
            return existing;
        }
        CompletableFuture<Boolean> probe = fetchSongUrl(mid, type)
                .thenApply(url -> url != null && !url.isBlank())
                .exceptionally(error -> {
                    Throwable cause = unwrap(error);
                    // “不可播放”/缺少 URL 是真实的业务结果（无版权、需要 VIP 等）。
                    // 其他错误——超时、429、5xx——都必须向上传播：把它们缓存成“无版权”
                    // 会让本来完全可播放的歌曲变灰（例如百万收藏中的《愿情》）。
                    if (cause instanceof ApiException api && api.getMessage() != null
                            && api.getMessage().contains("not playable")) {
                        return Boolean.FALSE;
                    }
                    throw new java.util.concurrent.CompletionException(cause);
                });
        probeInflight.put(key, probe);
        probe.whenComplete((result, error) -> probeInflight.remove(key, probe));
        return probe;
    }

    /** 将配置中的码流类型（"128" / "320" / "flac"）映射为接口的 file_type id。 */
    private static int fileTypeId(String type) {
        if (type == null) {
            return FILE_TYPE_MP3_128;
        }
        return switch (type) {
            case "flac" -> FILE_TYPE_FLAC;
            case "320" -> FILE_TYPE_MP3_320;
            default -> FILE_TYPE_MP3_128;
        };
    }

    // ---- 字段映射 ----------------------------------------------------------

    /** 将接口返回的一首歌曲对象映射为 {@link SongInfo}。 */
    private static SongInfo toSong(JsonObject song) {
        String mid = str(song, "mid");
        if (!mid.isBlank() && song.has("id")) {
            try {
                SONG_IDS.put(mid, song.get("id").getAsLong());
            } catch (Exception ignored) {
                // id 是可选的
            }
        }
        if (!mid.isBlank() && song.has("type")) {
            try {
                SONG_TYPES.put(mid, song.get("type").getAsInt());
            } catch (Exception ignored) {
                // type 是可选的
            }
        }
        String title = stripHtml(firstNonBlank(str(song, "name"), str(song, "title")));
        StringBuilder artist = new StringBuilder();
        JsonArray singers = arr(song, "singer");
        if (singers != null) {
            for (JsonElement element : singers) {
                if (!element.isJsonObject()) {
                    continue;
                }
                String name = str(element.getAsJsonObject(), "name");
                if (name.isBlank()) {
                    continue;
                }
                if (artist.length() > 0) {
                    artist.append(" / ");
                }
                artist.append(name);
            }
        }
        String album = "";
        String cover = "";
        JsonObject albumObject = obj(song, "album");
        if (albumObject != null) {
            album = str(albumObject, "name");
            String albumMid = firstNonBlank(str(albumObject, "mid"), stripCoverSuffix(str(albumObject, "pmid")));
            if (!albumMid.isBlank()) {
                cover = "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + albumMid + ".jpg";
            }
        }
        if (cover.isBlank()) {
            // 单曲 / 翻唱没有专辑 mid 时，QQ 音乐网页用 vs[1] 当歌曲封面（T062）。
            JsonArray vs = arr(song, "vs");
            if (vs != null && vs.size() > 1 && vs.get(1).isJsonPrimitive()) {
                String pmid = vs.get(1).getAsString();
                if (!pmid.isBlank()) {
                    cover = "https://y.gtimg.cn/music/photo_new/T062R300x300M000" + pmid + ".jpg";
                }
            }
        }
        int duration = num(song, "interval");
        return new SongInfo(mid, title, artist.toString(), album, duration, cover, isVipOnly(song));
    }

    /** 专辑封面 id 有时带 {@code _5} 之类的后缀；将其去掉。 */
    private static String stripCoverSuffix(String pmid) {
        return pmid.replaceAll("_\\d+$", "");
    }

    /** 去掉搜索结果里的高亮标签（如 {@code <em>关键词</em>}）。 */
    private static String stripHtml(String s) {
        return s == null ? "" : s.replaceAll("<[^>]+>", "");
    }

    /**
     * 歌曲是否需要 VIP 账号才能播放。
     *
     * <p>{@code pay.pay_play}（以及代码兼容的 {@code payplay}）才表示播放权限：
     * 0 = 免费，1+ = 需要 VIP。{@code pay_month} 在很多免费歌曲上也不为 0，
     * {@code price_track} 是付费专辑价格，因此两者都不能用来判断。</p>
     */
    private static boolean isVipOnly(JsonObject song) {
        JsonObject pay = obj(song, "pay");
        if (pay == null) {
            return false;
        }
        if (num(pay, "pay_play") > 0) {
            return true;
        }
        return num(pay, "payplay") > 0;
    }

    /** 记录一次已认证调用的失败；连续两次意味着 Cookie 已失效。 */
    private static void noteAuthFailure() {
        if (AUTH_FAILURES.incrementAndGet() >= 2) {
            AUTH_FAILURES.set(0);
            Runnable handler = onAuthExpired;
            if (handler != null) {
                handler.run();
            }
        }
    }

    /** 已认证调用成功后清零失败计数。 */
    private static void noteAuthSuccess() {
        AUTH_FAILURES.set(0);
    }
}

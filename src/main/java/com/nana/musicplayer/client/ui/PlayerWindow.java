package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.client.font.FontService;
import com.nana.musicplayer.client.font.LoadedFont;
import com.nana.musicplayer.client.lyric.LyricLineRenderer;
import com.nana.musicplayer.network.Payloads;
import com.nana.musicplayer.music.MusicLibrary;
import com.nana.musicplayer.music.PlaylistInfo;
import com.nana.musicplayer.music.RecentSongs;
import com.nana.musicplayer.music.SongInfo;
import com.nana.musicplayer.util.TextWidthLimit;
import io.github.ssbaxys.lumina.anim.Easing;
import io.github.ssbaxys.lumina.anim.Motion;
import io.github.ssbaxys.lumina.anim.Playback;
import io.github.ssbaxys.lumina.event.PointerEvent;
import io.github.ssbaxys.lumina.event.ScrollEvent;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.reactive.Signal;
import io.github.ssbaxys.lumina.markup.Bindings;
import io.github.ssbaxys.lumina.markup.MarkupView;
import io.github.ssbaxys.lumina.neoforge.LuminaFonts;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.node.UiRoot;
import io.github.ssbaxys.lumina.render.Shadow;
import io.github.ssbaxys.lumina.render.TextureRef;
import io.github.ssbaxys.lumina.widget.Select;
import io.github.ssbaxys.lumina.widget.VirtualList;
import io.github.ssbaxys.lumina.render.TextMetrics;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.style.State;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.Button;
import io.github.ssbaxys.lumina.widget.Icon;
import io.github.ssbaxys.lumina.widget.Label;
import io.github.ssbaxys.lumina.widget.ScrollPanel;
import io.github.ssbaxys.lumina.widget.Spinner;
import io.github.ssbaxys.lumina.widget.Tooltip;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Lumina 播放器窗口的歌曲/歌单数据与列表逻辑。
 *
 * <p>歌单列在登录时依次显示内置的 {@code 我喜欢、百万收藏、每日30首、最近播放}，
 * 未登录时只显示“最近播放”；其后是账号歌单（名称非空，并排除已展示的内置歌单）。
 * “百万收藏”和“每日30首”受歌单设置里的推荐歌单开关控制：关闭后不显示、也不会在拉取账号歌单时
 * 额外拉取；开启时会立即拉取并在歌单列表中显示。打开某一行会加载对应歌单，其中“百万收藏”和
 * “每日30首”先显示本地缓存、再在后台刷新。</p>
 *
 * <p>列表由 Lumina 的 {@code VirtualList} 按需绘制（{@code paintSongRow} / {@code paintPlaylistRow}），
 * 行内容由绘制回调直接渲染；窗口布局与样式由 {@code player_main.html} / {@code player_main.css} 描述。</p>
 */
public final class PlayerWindow {
    private static final String CSS_LINK =
            "<link rel=\"stylesheet\" href=\"nanamusicplayer:ui/player_main.css\">";
    private static final String[] COVERS = {"cover-a", "cover-b", "cover-c", "cover-d", "cover-e"};
    /** 封面仅按屏幕上的可见内容拉取；同时只保留少量下载在进行中。 */
    private static final int MAX_CONCURRENT_COVERS = 6;
    /** 预取缓冲行数；当前未使用（列表由 VirtualList 按需绘制，封面在绘制可见行时拉取）。 */
    private static final int COVER_BUFFER_ROWS = 6;
    private static final float COVER_CORNER = 0.14f;
    private static final java.util.Map<String, Long> LIKE_ANIM =
            new java.util.concurrent.ConcurrentHashMap<>();
    static final float SONG_ROW_HEIGHT = 24f;
    static final float PLAYLIST_ROW_HEIGHT = 28f;
    /** “添加到歌单”选择器的行高（与侧边栏的行高相互独立）。 */
    private static final float PICKER_ROW_HEIGHT = 20f;
    /** “正在播放”队列页的行高、字号与删除按钮尺寸。 */
    private static final float QUEUE_ROW_HEIGHT = 16f;
    private static final float QUEUE_FONT = 0.8f;
    private static final float QUEUE_CLOSE_SIZE = 8f;
    private static final String CLOSE_CIRCLE_ICON =
            "nanamusicplayer:textures/gui/icons/close-circle.png";
    private static final String QUALITY_ICON_RQ =
            "nanamusicplayer:textures/gui/icons/regular-quality.png";
    private static final String QUALITY_ICON_HQ =
            "nanamusicplayer:textures/gui/icons/high-quality.png";
    private static final String QUALITY_ICON_SQ =
            "nanamusicplayer:textures/gui/icons/super-quality.png";
    private static final String LYRICS_ICON_OFF =
            "nanamusicplayer:textures/gui/icons/lyrics-dis.png";
    private static final String LYRICS_ICON_ON =
            "nanamusicplayer:textures/gui/icons/lyrics-en.png";
    private static final Set<String> COVERS_IN_FLIGHT = new HashSet<>();
    private static final Signal<Float> POSITION = Signal.of(0f);
    /** 代码写入 POSITION 时置位，避免滑块的变化回调触发跳转。 */
    private static boolean syncingProgress;
    /** 用户上次拖动滑块的时间；在这之后的一小段时间内暂停位置同步。 */
    private static long lastSeekAt;
    /** 正在拖动进度条：拖动期间只更新滑块、不跳转，松开后才执行。 */
    private static boolean draggingSeek;
    /** 拖动中挂起的跳转位置（0..1），松开后消费。 */
    private static float pendingSeek = Float.NaN;
    /** 正在 seek 的目标秒数：seek 完成前时间标签显示它，避免先回跳旧时间。 */
    private static float seekLabelSeconds = -1f;
    private static boolean pumpingCovers;
    private static boolean coverRefreshScheduled;

    private static final List<PlaylistInfo> PLAYLISTS = new ArrayList<>();
    private static List<SongInfo> SONGS = List.of();
    private static int selectedIndex;
    /** 上次选中的歌单；窗口重建后据此恢复。 */
    private static String lastSelectedPlaylistId;
    private static String subtitle = "加载中...";
    private static MarkupView root;
    private static boolean playlistsLoaded;
    /** 最近一次账号歌单列表（用于“喜欢”列表延迟加载完成后重建界面）。 */
    private static List<PlaylistInfo> lastPlaylists = List.of();
    /** 防止在“喜欢”缓存加载期间重复进入首次构建流程。 */
    private static boolean likeWaitPending;
    /** 上次成功读取的“喜欢”歌曲，缓存正在写入时用它兜底。 */
    private static List<SongInfo> lastLikedSongs = List.of();

    private PlayerWindow() {
    }

    /** 忘记上次停留的列表页签（离开世界时调用）。 */
    public static void resetListTabMemory() {
        rememberedListTab = "playlists";
    }

    /** 打开屏幕歌词摆放编辑器。 */
    static void moveLyrics() {
        LyricEditor.open();
    }

    /**
     * 由 markup 的 onBuild 钩子调用（每次热重载后也会调用）：为当前界面注册 MusicLibrary
     * 的歌曲回调。加载回调是判断歌曲是否仍在下载的唯一信号，播放栏的加载动画依赖它们；
     * Lumina 播放栏没有其他组件代为绑定，因此需要在这里自行注册。
     */
    public static void bindCallbacks() {
        var library = MusicLibrary.get();
        library.setOnSongLoading((requestId, song) -> Minecraft.getInstance().execute(() -> {
            if (!library.isCurrentPlayRequest(requestId)) {
                return;
            }
            // 加载中不替换播放栏：只有真正成功开始播放后才更新标题和封面，
            // 失败时自然保持上一首正常播放的歌曲。
            nowLoading = true;
        }));
        library.setOnSongReady((requestId, song) -> Minecraft.getInstance().execute(() -> {
            if (!library.isCurrentPlayRequest(requestId)) {
                return;
            }
            nowLoading = false;
            refreshRecentPlaylistCover(song);
            // 被动切歌（房间同步）也必须刷新列表行的播放高亮。
            refreshLists();
            // 一起听：把开始的曲目通知房间（不在房间时为空操作）。
            // 远程播放不能回传，否则双方客户端会不断重发 PLAY，
            // 进度会一直跳回 0:00。
            boolean remote = RoomPlaybackSync.consumeApplying(song);
            // 房主的本地队列播放会自动同步到房间歌单；从房间歌曲列表播放时不用重复提交。
            // 队员不能把客户端列表导入房间。
            boolean roomQueue = "__room__".equals(library.controller().currentPlaylistId());
            if (!remote && MusicRoomPanel.isMyRoomHost() && !roomQueue) {
                MusicRoomPanel.addSongToRoom(song);
            }
            if (!remote) {
                RoomBroadcaster.track(song, 0L);
            }
        }));
        bindFailureNotifications();
        // 注意：歌曲/发现/搜索列表都是“纯绘制”列表（paintSongRow 每帧重绘），
        // 爱心和缓存标记的 Set 就绪后下一帧会自动反映。
        // 这里不要再调 refresh()，它会 invalidateLayout 触发整表重排，导致所有图标闪一下。
    }

    /**
     * 独立绑定失败/取消通知，客户端启动后即可生效，不依赖玩家窗口是否打开。
     * 这样即使房间自动播放或后台歌曲失败，也会留下“播放失败”消息。
     */
    public static void bindFailureNotifications() {
        var library = MusicLibrary.get();
        library.setOnSongFailed(failure -> {
            if (failure == null) {
                return;
            }
            SongInfo failed = failure.song();
            String songTitle = failed == null || failed.title() == null || failed.title().isBlank()
                    ? "未知歌曲" : failed.title();
            String reason = failure.reason() == null || failure.reason().isBlank()
                    ? "未知错误" : failure.reason();
            Minecraft.getInstance().execute(() -> {
                if (library.isCurrentPlayRequest(failure.requestId())) {
                    nowLoading = false;
                    RoomPlaybackSync.clearApplying();
                    restoreSongSelection();
                    SearchPanel.restoreSelection();
                }
                if (failure.showMessage()) {
                    // 自动切歌时失败歌曲可能已经开始加载下一首；失败消息仍然保留。
                    MessageCenter.addText("播放失败",
                            "歌曲「" + songTitle + "」播放失败：" + reason);
                }
            });
        });
        library.setOnPlaybackCancelled(cancelledId -> Minecraft.getInstance().execute(() -> {
            if (library.isCurrentPlayRequest(cancelledId)) {
                nowLoading = false;
                RoomPlaybackSync.clearApplying();
            }
        }));
    }

    /** 进房/退房切换播放队列后，让播放栏立即显示新队列当前歌曲而不是旧本地歌曲。 */
    public static void onRoomPlaybackContextChanged() {
        nowLoading = false;
        shownPlayingMid = null;
        shownSongMid = null;
        shownLoading = null;
    }

    /** 滑块绑定：播放位置（0..1）。 */
    public static Signal<Float> position() {
        return POSITION;
    }

    /** Slider callback: 拖动中只记录目标，松开后才真正跳转。 */
    public static void onSeek() {
        if (syncingProgress) {
            return;
        }
        if (draggingSeek) {
            // 拖动中：Slider 已把 POSITION 写到拖动位置，这里只记住目标。
            pendingSeek = POSITION.get();
            return;
        }
        // 键盘等非鼠标拖动：立即跳转。
        seekTo(POSITION.get());
    }

    /** 鼠标按在进度条上时记录拖动开始（PlayerScreen 在 UI 处理之前调用）。 */
    static void onMousePressed(float x, float y) {
        UiElement slider = find("progress-slider");
        if (slider == null || slider.width() <= 0f) {
            return;
        }
        if (x >= slider.screenX() && x <= slider.screenX() + slider.width()
                && y >= slider.screenY() && y <= slider.screenY() + slider.height()) {
            draggingSeek = true;
            pendingSeek = POSITION.get();
        }
    }

    /** SeekBar 按下时开始拖动：只记录目标，松手才真正 seek。 */
    static void beginSeekDrag() {
        draggingSeek = true;
        pendingSeek = POSITION.get();
    }

    /** 鼠标松开：执行拖动期间挂起的跳转。 */
    static void onSeekReleased() {
        if (!draggingSeek) {
            return;
        }
        draggingSeek = false;
        if (Float.isNaN(pendingSeek)) {
            return;
        }
        float fraction = pendingSeek;
        pendingSeek = Float.NaN;
        seekTo(fraction);
    }

    /** 把 0..1 的播放位置应用到音频播放器并同步到房间。 */
    private static void seekTo(float fraction) {
        if (!MusicRoomPanel.can(com.nana.musicplayer.network.Payloads.PlaybackAction.SEEK)) {
            Toast.show("你没有调整进度的权限哦");
            return;
        }
        lastSeekAt = System.currentTimeMillis();
        var player = MusicLibrary.get().player();
        float duration = player.duration();
        if (duration > 0.5f) {
            float target = Math.max(0f, Math.min(1f, fraction)) * duration;
            // Seek 期间 position() 还是旧值：时间标签先按目标显示，避免出现"跳回旧时间再跳过去"。
            seekLabelSeconds = target;
            player.seek(target);
            RoomBroadcaster.seek((long) (target * 1000f));
        }
    }

    /** 让右侧歌曲列表显示房间歌单而不是当前歌单。 */
    public static void showRoomSongs(java.util.List<SongInfo> songs) {
        com.nana.musicplayer.NanaMusicPlayer.LOGGER.info(
                "[room] showRoomSongs size={} songList={}", songs == null ? -1 : songs.size(),
                songList != null);
        if (savedSongs == null) {
            savedSongs = new ArrayList<>(SONGS);
            savedPlaylist = currentPlaylist();
        }
        // fillSongs 会直接替换 SONGS 字段，因此不要直接原地修改该字段。
        fillSongs(null, songs == null ? List.of() : new ArrayList<>(songs));
        queueIsRoom = true;
        setText("songs-title-label", "房间歌曲");
    }

    /** 恢复之前显示的歌单。 */
    public static void exitRoomSongs() {
        if (savedSongs == null) {
            return;
        }
        List<SongInfo> restore = savedSongs;
        PlaylistInfo playlist = savedPlaylist;
        savedSongs = null;
        savedPlaylist = null;
        queueIsRoom = false;
        try {
            fillSongs(playlist, restore);
        } finally {
            setText("songs-title-label", selectedIndex >= 0 && selectedIndex < PLAYLISTS.size()
                    ? PLAYLISTS.get(selectedIndex).name() : "歌曲");
        }
    }

    private static List<SongInfo> savedSongs;
    /** 当前激活的播放队列来自房间歌单时为 true。 */
    private static boolean queueIsRoom;
    private static PlaylistInfo savedPlaylist;

    /** 右侧歌曲列表正在显示房间歌单时为 true。 */
    public static boolean isRoomSongsShown() {
        return savedSongs != null;
    }

    /** 每帧：把当前成员在房间中没有权限使用的播放栏控件置灰。 */
    private static void tickRoomPermissions() {
        boolean inRoom = MusicRoomPanel.isMember();
        boolean canPlay = !inRoom || MusicRoomPanel.can(
                com.nana.musicplayer.network.Payloads.PlaybackAction.PAUSE);
        boolean canSkip = !inRoom || MusicRoomPanel.can(
                com.nana.musicplayer.network.Payloads.PlaybackAction.NEXT);
        boolean canSeek = !inRoom || MusicRoomPanel.can(
                com.nana.musicplayer.network.Payloads.PlaybackAction.SEEK);
        setEnabledIfPresent("btn-play", canPlay);
        setEnabledIfPresent("btn-prev", canSkip);
        setEnabledIfPresent("btn-next", canSkip);
        setEnabledIfPresent("progress-slider", canSeek);
    }

    private static void setEnabledIfPresent(String id, boolean enabled) {
        UiElement element = find(id);
        if (element != null && element.isEnabled() != enabled) {
            element.setEnabled(enabled);
        }
    }

    /** 每帧：把播放器位置同步到滑块和两个时间标签。 */
    public static void tickProgress() {
        if (!(Minecraft.getInstance().screen instanceof PlayerScreen)) {
            return;
        }
        var player = MusicLibrary.get().player();
        float duration = player.duration();
        if (duration <= 0.5f) {
            setTime("elapsed-label", 0);
            setTime("total-label", 0);
            return;
        }
        if (draggingSeek) {
            // 拖动中：保留滑块位置，时间标签跟随拖动位置，不覆盖 POSITION。
            // 松开由 PlayerScreen.mouseReleased -> onSeekReleased() 提交跳转。
            float fraction = Float.isNaN(pendingSeek) ? 0f : pendingSeek;
            setTime("elapsed-label", Math.round(fraction * duration));
            setTime("total-label", Math.round(duration));
            return;
        }
        if (player.isSeeking()) {
            // seek 完成前 position() 还是旧值：显示目标位置，避免时间先回跳再跳过去。
            float shown = seekLabelSeconds >= 0f ? seekLabelSeconds : player.position();
            setTime("elapsed-label", Math.round(shown));
            setTime("total-label", Math.round(duration));
            return;
        }
        seekLabelSeconds = -1f;
        if (System.currentTimeMillis() - lastSeekAt > 400L) {
            syncingProgress = true;
            try {
                POSITION.set(Math.max(0f, Math.min(1f, player.position() / duration)));
            } finally {
                syncingProgress = false;
            }
        }
        setTime("elapsed-label", Math.round(player.position()));
        setTime("total-label", Math.round(duration));
    }

    // ---------------------------------------------------------------- 播放控制

    private static final String ICON_PLAY = "nanamusicplayer:textures/gui/icons/play.png";
    private static final String ICON_PAUSE = "nanamusicplayer:textures/gui/icons/pause.png";
    private static final String ICON_SEQUENCE =
            "nanamusicplayer:textures/gui/icons/sequential-play.png";
    private static final String ICON_SHUFFLE =
            "nanamusicplayer:textures/gui/icons/shuffle-play.png";
    private static final String ICON_REPEAT_ONE =
            "nanamusicplayer:textures/gui/icons/repeat-one.png";
    private static final String ICON_VOLUME = "nanamusicplayer:textures/gui/icons/volume.png";
    private static final String ICON_VOLUME_MUTE =
            "nanamusicplayer:textures/gui/icons/volume-cross.png";

    private static Boolean shownPlaying;
    /** 正在进行的播放/暂停图标翻转动画；播放栏只有一个播放按钮，用一个静态字段即可。 */
    private static Playback playIconTransition;
    private static String shownMode;
    private static Boolean shownMuted;
    private static String shownSongMid;
    private static String shownCoverMid;
    private static float shownCoverWidth;
    private static boolean nowLoading;
    private static Boolean shownLoading;
    /** 播放栏“加载中”占位的 Lumina 点状动画。 */
    private static Spinner nowLoadingSpinner;
    /** 点状加载动画的灰色，与界面次要文字一致。 */
    private static final int LOADING_DOTS_COLOR = 0xFF808080;
    private static String shownPlayingMid;
    /** “定位正在播放”时高亮的行，在一秒内淡出。 */
    private static String flashMid;
    private static long flashUntil;
    private static final long FLASH_DURATION = 1000L;

    /**
     * 已登录即保存了 QQ 号（登录时写入，退出登录时清空）。
     * 这是供房间状态上报使用的公开登录检查。
     */
    public static boolean loggedInNow() {
        return loggedIn();
    }

    /** 0 = 无，2 = VIP（含 star），3 = SVIP（与上报的状态码一致）。 */
    public static int vipKindNow() {
        String kind = MusicLibrary.get().cachedVipKind();
        return switch (kind == null ? "" : kind) {
            case "svip" -> 3;
            case "vip", "star" -> 2;
            default -> 0;
        };
    }

    static boolean loggedIn() {
        String uin = com.nana.musicplayer.config.MusicPlayerConfig.qqUin();
        return uin != null && !uin.isBlank();
    }

    private static String currentPlaylistId() {
        return selectedIndex >= 0 && selectedIndex < PLAYLISTS.size()
                ? PLAYLISTS.get(selectedIndex).id()
                : RecentSongs.PLAYLIST_ID;
    }

    public static void togglePlay() {
        var player = MusicLibrary.get().player();
        var controller = MusicLibrary.get().controller();
        boolean playing = player.isPlaying() || player.isPaused();
        if (playing && !MusicRoomPanel.can(com.nana.musicplayer.network.Payloads.PlaybackAction.PAUSE)) {
            Toast.show("你没有暂停播放的权限哦");
            return;
        }
        if (player.isPlaying() || player.isPaused()) {
            boolean wasPaused = player.isPaused();
            player.togglePause();
            if (wasPaused) {
                RoomBroadcaster.resume();
            } else {
                RoomBroadcaster.pause();
            }
        } else if (controller.currentSong() != null) {
            if (!MusicRoomPanel.can(com.nana.musicplayer.network.Payloads.PlaybackAction.PLAY)) {
                Toast.show("你没有播放的权限哦");
                return;
            }
            if (controller.currentIndex() >= 0) {
                controller.playAt(controller.currentIndex());
            } else {
                controller.resumeCurrent();
            }
        }
    }

    public static void previousSong() {
        if (!MusicRoomPanel.can(com.nana.musicplayer.network.Payloads.PlaybackAction.PREV)) {
            Toast.show("你没有切歌的权限哦");
            return;
        }
        MusicLibrary.get().controller().previous();
    }

    /** 清除两个歌曲列表的灰色选中行（例如播放搜索结果之后）。 */
    public static void clearListSelections() {
        if (songList != null) {
            songList.select(-1);
        }
        if (discoverList != null) {
            discoverList.select(-1);
        }
    }

    /**
     * 把歌曲列表的选中行恢复为最近一次成功播放的歌曲；没有成功播放记录时清除。
     * 用于选歌失败或被拦截时，避免失败行残留为“当前播放”高亮。
     */
    static void restoreSongSelection() {
        SongInfo started = MusicLibrary.get().controller().startedSong();
        if (songList != null) {
            int index = started == null ? -1 : SONGS.indexOf(started);
            songList.select(index);
            songList.refresh();
        }
    }

    public static void nextSong() {
        if (!MusicRoomPanel.can(com.nana.musicplayer.network.Payloads.PlaybackAction.NEXT)) {
            Toast.show("你没有切歌的权限哦");
            return;
        }
        if (onDiscoverLastSong() && !DISCOVER_NEXT.isEmpty()) {
            rolloverDiscover();
            return;
        }
        MusicLibrary.get().controller().next();
    }

    public static void cycleMode() {
        String[] modes = {"sequence", "shuffle", "repeat_one"};
        String current = com.nana.musicplayer.config.MusicPlayerConfig.playMode();
        int index = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(current)) {
                index = i;
                break;
            }
        }
        com.nana.musicplayer.config.MusicPlayerConfig.setPlayMode(modes[(index + 1) % modes.length]);
        MusicLibrary.get().controller().syncMode();
    }

    private static final Signal<Boolean> VOLUME_OPEN = Signal.of(false);

    public static Signal<Boolean> volumeOpen() {
        return VOLUME_OPEN;
    }

    private static final Signal<Boolean> QUEUE_OPEN = Signal.of(false);

    public static Signal<Boolean> queueOpen() {
        return QUEUE_OPEN;
    }

    /** 播放队列页：关闭时向右滑出的时长（与页面切换动画一致）。 */
    private static final long QUEUE_SLIDE_MS = 220L;
    private static boolean queueClosing;
    /** 刚显示、还在等布局给出面板宽度。 */
    private static boolean queueSlideWaiting;
    private static boolean queueSlideAnimating;
    private static long queueSlideStart;
    private static float queueSlideFrom;
    private static float queueSlideTo;
    private static float queueSlideCurrent;
    private static float queueSlideDistance;

    private static final Signal<Boolean> MESSAGE_OPEN = Signal.of(false);

    public static Signal<Boolean> messageOpen() {
        return MESSAGE_OPEN;
    }

    /** 有新消息时消息按钮显示的图标由该信号切换。 */
    public static Signal<Boolean> messageNew() {
        return MessageCenter.hasNew();
    }

    /** 消息通知页：从 rail 右侧滑入 / 滑出的时长。 */
    private static final long MESSAGE_SLIDE_MS = 220L;
    private static boolean messageClosing;
    /** 刚显示、还在等布局给出面板宽度。 */
    private static boolean messageSlideWaiting;
    private static boolean messageSlideAnimating;
    private static long messageSlideStart;
    private static float messageSlideFrom;
    private static float messageSlideTo;
    private static float messageSlideCurrent;
    private static float messageSlideDistance;

    /** 当前音量（0..1）；每帧从播放器同步，调整时写回配置。 */
    private static final Signal<Float> VOLUME = Signal.of(1f);

    public static Signal<Float> volume() {
        return VOLUME;
    }

    /** 滑块回调：把拖动的音量应用到播放器并写入配置。 */
    public static void onVolumeChanged() {
        float value = Math.max(0f, Math.min(1f, VOLUME.get()));
        MusicLibrary.get().player().setVolume(value);
        com.nana.musicplayer.config.MusicPlayerConfig.setVolume(value);
    }

    private static boolean closingVolume;

    /** 以短暂的弹出/淡出动画打开或关闭小音量面板。 */
    public static void toggleVolumePopup() {
        if (VOLUME_OPEN.peek() && !closingVolume) {
            closeVolumePopup();
            return;
        }
        closingVolume = false;
        placeVolumePopup();
        VOLUME_OPEN.set(true);
        UiElement popup = find("volume-popup");
        if (popup != null) {
            popup.stopAnimations();
            popup.animate(Styles.OPACITY).from(0f).to(1f).duration(0.14f).ease(Easing.OUT_CUBIC).play();
            popup.animate(Styles.SCALE).from(0.92f).to(1f).duration(0.14f).ease(Easing.OUT_BACK).play();
        }
    }

    /** 关闭音量面板（透明背景层会调用此方法）；先播放淡出动画。 */
    public static void closeVolumePopup() {
        if (!VOLUME_OPEN.peek() || closingVolume) {
            return;
        }
        closingVolume = true;
        UiElement popup = find("volume-popup");
        if (popup == null) {
            closingVolume = false;
            VOLUME_OPEN.set(false);
            return;
        }
        popup.stopAnimations();
        popup.animate(Styles.SCALE).from(1f).to(0.92f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        popup.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    VOLUME_OPEN.set(false);
                    closingVolume = false;
                    popup.stopAnimations();
                    popup.clearAnimatedStyle(Styles.OPACITY);
                    popup.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    private static void updateVolumeValue() {
        if (find("volume-value") instanceof Label label) {
            label.text(Math.round(VOLUME.peek() * 100f) + "%");
        }
    }

    /** 每帧：刷新播放控制图标与正在播放标签，并驱动窗口中其它每帧更新。 */
    public static void tickPlayer() {
        syncTransportIcons();
        LOGGED_IN.set(loggedIn());
        if (LOGOUT_OPEN.peek()) {
            centerLogoutDialog();
        }
        if (VOLUME_OPEN.peek()) {
            placeVolumePopup();
        }
        if (pendingScrollRestore && songList != null && songList.height() > 0f) {
            // 列表页签切换可能重建列表；重新滚动到记忆的偏移位置。
            songList.scrollTo(rememberedSongScroll, false);
            pendingScrollRestore = false;
        }
        if (restorePending && songList != null && songList.height() > 0f) {
            // 列表已完成布局：恢复窗口关闭前保存的滚动偏移。
            // 歌单列表在“发现”页签下可能被隐藏，因此不能用它作为恢复的前提条件。
            songList.scrollTo(rememberedSongScroll, false);
            if (playlistList != null && playlistList.height() > 0f) {
                playlistList.scrollTo(rememberedPlaylistScroll, false);
            }
            restorePending = false;
        }
        if (!restorePending && songList != null && playlistList != null) {
            rememberedPlaylist = selectedIndex;
            rememberedPlaylistScroll = playlistList.scrollOffset();
            rememberedSongScroll = songList.scrollOffset();
        }

        if (shownLogoutColor == null || shownLogoutColor != loggedIn()) {
            shownLogoutColor = loggedIn();
            UiElement logoutText = find("menu-logout-text");
            if (logoutText != null) {
                logoutText.setStyle(logoutText.inlineStyle().toBuilder()
                        .set(Styles.TEXT_COLOR, shownLogoutColor ? 0xFFE04B4B : 0xFFB9B9B9)
                        .build());
            }
        }
        tickExtras();
        ensureAvatar();
        tickQrLogin();
        VOLUME.set(MusicLibrary.get().player().volume());
        if (VOLUME_OPEN.peek()) {
            updateVolumeValue();
        }
        SearchPanel.tick();
        tickProgressBreath();
        if (SETTINGS_OPEN.peek()) {
                updateSettingsIndicator();
            updateLyricColorPreview();
        }
        BackgroundManager.sync();
        if (playlistHighlight != null) {
            playlistHighlight.index(selectedIndex);
        }
        if (SETTINGS_OPEN.peek() && SETTINGS_PLAYLIST.peek()) {
            UiElement idInput = find("daily30-id-input");
            if (idInput instanceof io.github.ssbaxys.lumina.widget.TextField field) {
                boolean focused = field.isFocused();
                if (daily30Focused && !focused) {
                            }
                daily30Focused = focused;
            }
        }
        if (songHighlight != null) {
            SongInfo playingSong = MusicLibrary.get().controller().startedSong();
            songHighlight.index(playingSong == null ? -1 : SONGS.indexOf(playingSong));
        }
        SearchPanel.tickHighlight();
        // 让“定位正在播放”的高亮动画持续一秒。
        if (flashMid != null) {
            if (System.currentTimeMillis() < flashUntil) {
                if (songList != null) {
                    songList.refresh();
                }
            } else {
                flashMid = null;
                if (songList != null) {
                    songList.refresh();
                }
            }
        }
        Toast.tick();
        placeSettingsCard();
        if (ACCENT_PICKER_OPEN.peek()) {
            placeAccentPicker();
        }
        if (ABOUT_OPEN.peek()) {
            placeAboutCard();
        }
        tickMoreHover();
        if (SONG_MENU_OPEN.peek()) {
            placeSongMenu();
            tickShareMenu();
        }
        if (SHARE_CARD_OPEN.peek()) {
            placeShareCard();
            tickShareQuery();
        }
        if (ADD_TO_PLAYLIST_OPEN.peek()) {
            placeAddToPlaylistCard();
        }
        MusicRoomPanel.tick();
        tickRoomPermissions();
        tickPageSlide();
        tickQueueSlide();
        if (QUEUE_OPEN.peek() && queueList != null) {
            int queueVersion = MusicLibrary.get().controller().queueVersion();
            if (queueVersion != shownQueueVersion) {
                refreshQueueList();
            }
        }
        tickMessageSlide();
        if (MESSAGE_OPEN.peek() && messageList != null) {
            if (MessageCenter.hasNew().peek()) {
                MessageCenter.markRead();
            }
            if (MessageCenter.version() != shownMessageVersion) {
                refreshMessageList();
            }
        }
        tickMessageTooltip();
        tickMessageBadge();
        tickDiscover();
        if (SETTINGS_OPEN.peek() && SETTINGS_LOG.peek()
                && System.currentTimeMillis() - lastLogRefresh > 1000L) {
            lastLogRefresh = System.currentTimeMillis();
            refreshPlayLog();
        }
    }

    /** 音质图标（RQ/HQ/SQ）与歌词开关图标。 */
    private static void tickExtras() {
        String quality = com.nana.musicplayer.config.MusicPlayerConfig.quality();
        if (!quality.equals(shownQuality)) {
            // 元素还没就绪时不要记下状态，下一帧再试，避免按钮停在 HTML 里的默认图标。
            if (find("btn-quality") instanceof Button button) {
                shownQuality = quality;
                button.icon(IconTextures.ref(qualityIcon(quality)));
            }
        }
        boolean lyrics = com.nana.musicplayer.config.MusicPlayerConfig.lyrics();
        if (shownLyrics != null && shownLyrics == lyrics) {
            return;
        }
        if (find("btn-lyrics") instanceof Button button) {
            shownLyrics = lyrics;
            button.icon(IconTextures.ref(lyrics ? LYRICS_ICON_ON : LYRICS_ICON_OFF));
        }
    }

    /** 进度条已播进度缓慢呼吸：播放中才呼吸，暂停/未播放则冻结。 */
    private static void tickProgressBreath() {
        if (seekBar == null) {
            return;
        }
        if (!MusicLibrary.get().player().isPlaying()) {
            // 暂停或未播放：呼吸冻结（保持上一次颜色，未播放时保持默认品牌色）。
            return;
        }
        // 约 3 秒一个完整呼吸周期，每 125ms 量化一档（24 档）避免每帧重建样式。
        int step = (int) ((System.currentTimeMillis() % 3000L) / 125L);
        if (step == breathStep) {
            return;
        }
        breathStep = step;
        int brand = accentColor();
        float t = (float) ((Math.sin(step / 24.0 * Math.PI * 2.0) + 1.0) / 2.0);
        int accent = Color.lerp(Color.darken(brand, 0.05f), Color.lighten(brand, 0.05f), t);
        seekBar.setStyle(seekBar.inlineStyle().toBuilder()
                .set(Styles.ACCENT_COLOR, accent)
                .build());
    }

    /** 配置里保存的 RQ/HQ/SQ 与按钮上显示的中文标签之间的映射。 */
    private static String qualityIcon(String quality) {
        return switch (quality) {
            case "HQ" -> QUALITY_ICON_HQ;
            case "SQ" -> QUALITY_ICON_SQ;
            default -> QUALITY_ICON_RQ;
        };
    }

    public static void cycleQuality() {
        // 配置值与按钮显示的缩写保持一致：RQ / HQ / SQ。
        String[] qualities = {"RQ", "HQ", "SQ"};
        String current = com.nana.musicplayer.config.MusicPlayerConfig.quality();
        int index = 0;
        for (int i = 0; i < qualities.length; i++) {
            if (qualities[i].equals(current)) {
                index = i;
                break;
            }
        }
        com.nana.musicplayer.config.MusicPlayerConfig.setQuality(
                qualities[(index + 1) % qualities.length]);
        tickExtras();
    }

    public static void toggleLyrics() {
        boolean enabled = !com.nana.musicplayer.config.MusicPlayerConfig.lyrics();
        com.nana.musicplayer.config.MusicPlayerConfig.setLyrics(enabled);
        tickExtras();
    }

    private static void syncTransportIcons() {
        var player = MusicLibrary.get().player();
        boolean playing = player.isPlaying();
        if (shownPlaying == null || shownPlaying != playing) {
            // 首次出现不做动画，之后的播放/暂停切换绕垂直轴翻转并在侧面换图标。
            boolean animate = shownPlaying != null;
            shownPlaying = playing;
            setControlIcon("btn-play", playing ? ICON_PAUSE : ICON_PLAY, 11f, animate);
        }
        String mode = com.nana.musicplayer.config.MusicPlayerConfig.playMode();
        if (!mode.equals(shownMode)) {
            shownMode = mode;
            setControlIcon("btn-mode", modeIcon(mode), 10f);
        }
        boolean muted = player.volume() <= 0f;
        if (shownMuted == null || shownMuted != muted) {
            shownMuted = muted;
            setControlIcon("btn-volume", muted ? ICON_VOLUME_MUTE : ICON_VOLUME, 10f);
        }
        // 播放栏只显示最近一次真正成功开始播放的歌曲，不显示下载中或失败的选择。
        SongInfo song = MusicLibrary.get().controller().startedSong();
        String playingMid = playingMid();
        if (shownPlayingMid == null || !shownPlayingMid.equals(playingMid)) {
            shownPlayingMid = playingMid;
            if (songList != null) {
                // 让列表选中项保持为最近一次成功播放的行，避免失败/加载中的行
                // 残留为“当前播放”高亮。
                SongInfo current = MusicLibrary.get().controller().startedSong();
                int index = current == null ? -1 : SONGS.indexOf(current);
                songList.select(index);
                songList.refresh();
            }
        }
        boolean loading = nowLoading;
        String mid = song == null ? "" : song.mid();
        if (!mid.equals(shownSongMid) || shownLoading == null || shownLoading != loading) {
            shownSongMid = mid;
            shownLoading = loading;
            setText("now-title", song == null ? "未在播放" : clip(song.title(), 24));
            setText("now-artist", song == null ? "选择歌曲开始播放"
                    : clip(song.artist(), 28));
            UiElement artist = find("now-artist");
            if (artist != null) {
                artist.setVisible(!loading);
            }
            if (nowLoadingSpinner != null) {
                nowLoadingSpinner.setVisible(loading);
            }
            shownCoverMid = null;
        }
        if (song != null && !mid.isEmpty() && !mid.equals(shownCoverMid)
                && song.coverUrl() != null && !song.coverUrl().isEmpty()) {
            shownCoverMid = mid;
            String url = song.coverUrl();
            String midAtRequest = mid;
            CoverLoader.loadRaw(url, COVER_CORNER, texture -> {
                if (midAtRequest.equals(shownCoverMid)) {
                    setIconSized("player-cover", texture);
                }
            });
        }
        // 窗口打开后的第一帧，封面容器可能还没测出尺寸：等布局给出真实尺寸后再设置图标
        // （窗口尺寸变化时也重新设置）。
        UiElement coverCell = find("player-cover");
        if (song != null && coverCell != null && coverCell.width() > 0f
                && Math.abs(coverCell.width() - shownCoverWidth) > 0.5f
                && song.coverUrl() != null && !song.coverUrl().isEmpty()) {
            TextureRef cover = CoverLoader.rawTexture(song.coverUrl());
            if (cover != null) {
                shownCoverWidth = coverCell.width();
                setIconSized("player-cover", cover);
            }
        }
    }

    private static String modeIcon(String mode) {
        return switch (mode) {
            case "shuffle" -> ICON_SHUFFLE;
            case "repeat_one" -> ICON_REPEAT_ONE;
            default -> ICON_SEQUENCE;
        };
    }

    private static void setControlIcon(String id, String texture, float size) {
        setControlIcon(id, texture, size, false);
    }

    /** 替换控制按钮图标；播放/暂停用绕垂直轴的翻转切换图标。 */
    private static void setControlIcon(String id, String texture, float size, boolean animate) {
        UiElement box = find(id);
        if (box == null) {
            return;
        }
        if ("btn-play".equals(id)) {
            setPlayPauseIcon(box, texture, size, animate);
            return;
        }
        box.clearChildren();
        box.addChild(Icon.texture(IconTextures.ref(texture), size));
    }

    /**
     * 旧图标绕垂直轴压扁到侧面，换上新图标后再从侧面展开。翻转过程中只替换一次
     * 图标，不叠加旧版缩放/淡入动画；连续点击时直接落到最终图标，避免多个图标并存。
     */
    private static void setPlayPauseIcon(UiElement box, String texture, float size,
                                         boolean animate) {
        boolean interrupted = playIconTransition != null;
        if (playIconTransition != null) {
            playIconTransition.stop();
            playIconTransition = null;
        }
        if (!animate || interrupted || box.children().size() != 1
                || !(box.children().get(0) instanceof Icon oldIcon)) {
            box.clearChildren();
            box.addChild(Icon.texture(IconTextures.ref(texture), size));
            return;
        }

        // 旧图标先压扁到 0，侧面瞬间替换成新图标，再展开回 1。
        final float halfDuration = 0.09f;
        Icon[] nextIcon = new Icon[1];
        Motion fold = Motion.of(halfDuration, Easing.IN_CUBIC,
                progress -> oldIcon.setAnimatedStyle(Styles.SCALE_X, 1f - progress));
        Motion swap = Motion.call(() -> {
            box.removeChild(oldIcon);
            Icon icon = Icon.texture(IconTextures.ref(texture), size);
            icon.setAnimatedStyle(Styles.SCALE_X, 0f);
            box.addChild(icon);
            nextIcon[0] = icon;
        });
        Motion unfold = Motion.of(halfDuration, Easing.OUT_CUBIC,
                progress -> {
                    if (nextIcon[0] != null) {
                        nextIcon[0].setAnimatedStyle(Styles.SCALE_X, progress);
                    }
                });
        Playback playback = new Playback(Motion.sequence(fold, swap, unfold));
        playback.onFinish(() -> {
            if (playIconTransition == playback) {
                playIconTransition = null;
            }
            if (nextIcon[0] != null) {
                nextIcon[0].clearAnimatedStyle(Styles.SCALE_X);
            }
        });
        playIconTransition = playback;
        box.play(playback);
    }

    /** 更新“最近播放”行的数量和封面；若歌单列表已就绪则刷新其显示，不重排当前列表。 */
    private static void refreshRecentPlaylistCover(SongInfo played) {
        List<SongInfo> recent = RecentSongs.songs();
        if (recent.isEmpty()) {
            return;
        }
        String cover = recent.get(0).coverUrl();
        for (int i = 0; i < PLAYLISTS.size(); i++) {
            PlaylistInfo playlist = PLAYLISTS.get(i);
            if (RecentSongs.PLAYLIST_ID.equals(playlist.id())) {
                PLAYLISTS.set(i, new PlaylistInfo(playlist.id(), playlist.name(),
                        playlist.subtitle(), recent.size(), cover));
                if (playlistList != null) {
                    playlistList.items(PLAYLISTS);
                    playlistList.refresh();
                }
                // 列表打开时不要重排：否则播放下一首时新歌会跳到顶部。
                // 顺序在切换歌单时再刷新。
                return;
            }
        }
    }

    private static String playingMid() {
        SongInfo current = MusicLibrary.get().controller().startedSong();
        return current == null ? "" : current.mid();
    }

    // ---------------------------------------------------------------- 个人资料卡片

    private static final Signal<Boolean> PROFILE_OPEN = Signal.of(false);
    private static final Signal<Boolean> LOGIN_VISIBLE = Signal.of(false);
    private static final Signal<Boolean> QR_OPEN = Signal.of(false);
    private static final Signal<Boolean> COOKIE_OPEN = Signal.of(false);
    private static final Signal<String> COOKIE_TEXT = Signal.of("");
    private static long qrPollAt;
    /** 二维码登录成功一次后置位：停止轮询，避免手机端被重复登录。 */
    private static boolean qrCompleting;
    private static Boolean shownCloseHover;
    private static String shownQuality;
    /** 进度条呼吸的当前量化档位（避免每帧重建样式）。 */
    private static int breathStep = -1;
    private static final Signal<Boolean> MENU_OPEN = Signal.of(false);
    private static final Signal<Boolean> LOGGED_IN = Signal.of(false);
    private static final Signal<Boolean> VIP = Signal.of(false);
    private static final Signal<Boolean> SONG_MENU_OPEN = Signal.of(false);
    /** 歌曲菜单「分享」项的右侧子菜单。 */
    private static final Signal<Boolean> SHARE_MENU_OPEN = Signal.of(false);
    /** 分享给玩家的选人卡片。 */
    private static final Signal<Boolean> SHARE_CARD_OPEN = Signal.of(false);
    private static final Signal<String> SHARE_QUERY = Signal.of("");
    /** 主列表页是否可见（房间页由 MusicRoomPanel 管理）。 */
    private static final Signal<Boolean> MAIN_PAGE = Signal.of(true);
    private static final Signal<Boolean> ADD_TO_PLAYLIST_OPEN = Signal.of(false);
    private static final Signal<Boolean> SONG_PRELOAD = Signal.of(true);
    private static final Signal<Boolean> MILLION_PLAYLIST_ENABLED = Signal.of(true);
    private static final Signal<Boolean> DAILY30_PLAYLIST_ENABLED = Signal.of(true);
    private static final Signal<Boolean> FOLLOW_GAME_ZOOM = Signal.of(true);
    private static final Signal<Float> CUSTOM_ZOOM = Signal.of(1f);
    private static final Signal<String> APP_TITLE = Signal.of("");
    /** 窗口重新打开时恢复的列表页签（会话内记忆）。 */
    private static String rememberedListTab = "playlists";
    private static final Signal<Boolean> DISCOVER_TAB = Signal.of(false);
    private static final Signal<Boolean> PLAYLISTS_TAB = Signal.of(true);
    private static final Signal<Boolean> SETTINGS_OPEN = Signal.of(false);
    /** “关于”卡片。 */
    private static final Signal<Boolean> ABOUT_OPEN = Signal.of(false);
    private static boolean closingAbout;
    private static final Signal<Integer> SETTINGS_TAB = Signal.of(0);
    private static final String[] SETTINGS_TABS =
            {"歌单", "屏幕歌词", "主题外观", "歌曲缓存", "键位", "播放日志"};
    private static final float SETTINGS_TAB_HEIGHT = 24f;
    private static boolean closingSettings;
    private static SettingsTabIndicator settingsIndicator;
    private static final Signal<Boolean> SETTINGS_CACHE = Signal.of(false);
    private static final Signal<Boolean> SETTINGS_LYRIC = Signal.of(false);
    private static final Signal<Boolean> SETTINGS_APPEARANCE = Signal.of(false);
    private static final Signal<Boolean> SETTINGS_PLAYLIST = Signal.of(false);
    private static boolean daily30Focused;
    static final Signal<Float> BACKGROUND_BLUR = Signal.of(0f);
    private static final Signal<Boolean> ACCENT_PICKER_OPEN = Signal.of(false);
    private static final Signal<Integer> ACCENT_PICKER_COLOR = Signal.of(0xFFFFFFFF);
    private static boolean closingAccentPicker;
    /** 设置页 UI 强调色的预设顺序；第一个灰色就是此前主界面的默认强调色。 */
    private static final String[] ACCENT_PRESET_IDS =
            {"gray", "white", "red", "yellow", "green", "purple"};
    private static final int[] ACCENT_PRESET_COLORS =
            {0xFF9F9F9F, 0xFFFFFFFF, 0xFFFF5A5A, 0xFFFFD43B, 0xFF4CAF50, 0xFFA855F7};
    private static final String ACCENT_PRESET_CUSTOM = "custom";
    private static final Signal<Boolean> WEATHER_EFFECTS_ENABLED = Signal.of(true);
    /** 歌词颜色是否跟随当前封面取色（与配置同步）。 */
    private static final Signal<Boolean> LYRIC_FOLLOW_COVER = Signal.of(true);
    private static final Signal<Boolean> LYRIC_GRADIENT = Signal.of(false);
    private static final Signal<Float> LYRIC_GRADIENT_WIDTH = Signal.of(2.5f);
    private static final Signal<Float> LYRIC_GRADIENT_WIDTH_2 = Signal.of(2.5f);
    private static final Signal<String> LYRIC_PRESET = Signal.of("water");
    private static final Signal<String> LYRIC_ALIGNMENT = Signal.of("left");
    private static final Signal<String> LYRIC_COLOR_HEX = Signal.of("#FFFFFF");
    private static boolean lyricColorGuard;
    private static int shownLyricPreview = -1;
    private static io.github.ssbaxys.lumina.reactive.Subscription lyricFollowSub;
    private static io.github.ssbaxys.lumina.reactive.Subscription lyricGradientSub;
    private static io.github.ssbaxys.lumina.reactive.Subscription lyricPresetSub;
    private static io.github.ssbaxys.lumina.reactive.Subscription lyricAlignmentSub;
    private static io.github.ssbaxys.lumina.reactive.Subscription lyricColorSub;
    private static final java.util.List<io.github.ssbaxys.lumina.reactive.Subscription> lyricSubs =
            new java.util.ArrayList<>();
    private static final Signal<Float> LYRIC_FONT_SCALE = Signal.of(1.5f);
    private static final Signal<Float> LYRIC_TRANSLATION_SCALE = Signal.of(1.2f);
    private static final Signal<Float> LYRIC_TRANSLATION_ALPHA = Signal.of(0.69f);
    private static final Signal<Float> LYRIC_GLOW_RADIUS = Signal.of(3f);
    private static final Signal<Float> LYRIC_GLOW_STRENGTH = Signal.of(0.45f);
    private static final Signal<Float> LYRIC_OUTLINE_WIDTH = Signal.of(1f);
    private static final Signal<Float> LYRIC_OUTLINE_OPACITY = Signal.of(0.6f);
    private static final Signal<Float> LYRIC_INNER_GLOW_WIDTH = Signal.of(3f);
    private static final Signal<Float> LYRIC_INNER_GLOW_OPACITY = Signal.of(0.35f);
    private static final Signal<Float> LYRIC_UNSUNG_ALPHA = Signal.of(0.45f);
    private static final Signal<Float> LYRIC_CONTEXT_ALPHA = Signal.of(0.55f);
    private static final Signal<Float> LYRIC_LINES = Signal.of(3f);
    private static final Signal<Float> LYRIC_LINE_GAP = Signal.of(10f);
    private static final Signal<Float> LYRIC_MAX_CHARS = Signal.of(15f);
    private static final Signal<Boolean> SETTINGS_KEYS = Signal.of(false);
    private static final Signal<Boolean> SETTINGS_LOG = Signal.of(false);
    private static final Signal<Boolean> DEBUG_LOG = Signal.of(false);
    private static final Signal<Boolean> SETTINGS_PLACEHOLDER = Signal.of(true);

    /** 字体切换功能仅在安装 Caxton 时可用。 */
    private static final Signal<Boolean> CAXTON_AVAILABLE = Signal.of(false);
    /** 未缓存字体加载中；界面显示 Lumina 加载遮罩，已缓存字体不显示。 */
    private static final Signal<Boolean> FONT_LOADING = Signal.of(false);
    private static final Signal<String> UI_FONT_SELECTION =
            Signal.of(FontService.FOLLOW);
    private static final Signal<String> LYRIC_FONT_SELECTION =
            Signal.of(FontService.FOLLOW);
    private static Select<String> uiFontSelect;
    private static Select<String> lyricFontSelect;
    private static final ArrayDeque<FontJob> FONT_JOBS = new ArrayDeque<>();
    private static FontJob activeFontJob;
    private static boolean activeFontQuiet;
    private static long activeFontQuietStartedAt;
    /** 已缓存字体通常很快就读完；异常缓慢时再显示遮罩，避免长时间无反馈。 */
    private static final long QUIET_FONT_OVERLAY_DELAY_NANOS = 5_000_000_000L;
    /** 每个目标最近一次字体请求号；旧请求的结果晚到后直接丢弃。 */
    private static int uiFontRequestId;
    private static int lyricFontRequestId;
    /** 单线程加载字体，避免两个大字体同时生成时争抢内存和 CPU。 */
    private static final ExecutorService FONT_LOADER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "NanaMusicPlayer-FontLoader");
        thread.setDaemon(true);
        return thread;
    });
    private static int fontGeneration;
    /** 按 F9 时如果界面字体还在加载，等字体就绪后再创建主界面，避免首帧闪回资源包字体。 */
    private static boolean pendingPlayerScreenOpen;
    /** 上次看到的 Minecraft 全局字体，用于发现资源重载后重新加载手动字体。 */
    private static Object lastMinecraftFont;

    private record FontJob(FontService.Target target, String selection, int requestId) {
    }

    private static boolean capturingKey;
    private static String searchKeyword = "";
    private static int searchPage = 1;
    private static boolean searchLoading;
    private static boolean searchExhausted;
    private static Boolean shownLogoutColor;
    private static boolean closingMenu;
    private static final Signal<Boolean> LOGOUT_OPEN = Signal.of(false);
    private static boolean closingLogout;
    private static Boolean shownLyrics;
    private static final String DEFAULT_AVATAR =
            "nanamusicplayer:textures/gui/icons/user.png";
    /** 当前已应用头像的 QQ 号（uin）；null 表示重建后需要重新应用。 */
    private static String appliedAvatarUin;
    private static boolean closingProfile;
    private static VirtualList<SongInfo> songList;
    private static VirtualList<PlaylistInfo> playlistList;
    private static VirtualList<SongInfo> discoverList;
    private static List<SongInfo> DISCOVER_SONGS = List.of();
    private static List<SongInfo> DISCOVER_NEXT = List.of();
    private static boolean discoverLoading;
    private static boolean discoverPrefetching;
    private static PlaylistSelectionHighlight discoverHighlight;
    private static TabHighlight tabHighlight;
    private static RailHighlight railHighlight;
    private static int lastDiscoverIndex = -1;
    private static boolean debugBound;
    private static boolean refreshingZoom;
    private static boolean refreshingSongPreload;
    private static boolean refreshingRecommendPlaylists;
    /** 鼠标悬停在“更多”图标上的歌曲 mid（在 tick 中按屏幕坐标判定）。 */
    private static String moreHoverMid;
    /** 鼠标悬停在爱心图标上的歌曲 mid。 */
    private static String likeHoverMid;
    /** “更多”图标悬停背景的逐行淡入淡出状态。 */
    private static final java.util.Map<String, HoverFade> MORE_HOVER =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 简单的缓动值（0..1）。 */
    private static final class HoverFade {
        float value;
        float target;
    }

    /** 爱心放大用的逐行悬停缩放状态。 */
    private static final java.util.Map<String, HoverScale> LIKE_HOVER =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 单行的简单缓动值（1.0..1.2）。 */
    private static final class HoverScale {
        float value = 1f;
        float target = 1f;
    }
    private static SongInfo songMenuSong;
    /** 打开菜单时所属的歌单（发现/搜索来源为 null）。 */
    private static PlaylistInfo songMenuSource;
    private static VirtualList<PlaylistInfo> addToPlaylistList;
    private static boolean closingAddToPlaylist;
    /** 菜单“移除”项针对的歌单（仅自己的歌单）。 */
    private static PlaylistInfo removePlaylist;
    /** 本次会话中已添加的 "dirid|mid" 记录（覆盖没有缓存的歌单）。 */
    private static final Set<String> RECENT_ADDS = new HashSet<>();
    private static final List<PlaylistInfo> CREATED_PLAYLISTS = new ArrayList<>();
    private static float songMenuX;
    private static float songMenuY;
    /** 右键菜单：从点击位置向右下展开；否则贴“更多”按钮右侧。 */
    private static boolean songMenuAtCursor;
    private static boolean closingSongMenu;
    private static boolean closingShareMenu;
    /** 分享子菜单的悬停触发与关闭缓冲时间。 */
    private static final long SHARE_HOVER_MS = 500L;
    private static final long SHARE_CLOSE_GRACE_MS = 250L;
    private static final float SHARE_ROW_HEIGHT = 16f;
    private static final float SHARE_FONT = 0.7f;
    private static final List<Payloads.ShareTarget> SHARE_PLAYERS = new ArrayList<>();
    private static VirtualList<Payloads.ShareTarget> shareList;
    private static UUID shareSelected;
    private static SongInfo shareSong;
    private static boolean sharePlayersLoaded;
    private static boolean closingShareCard;
    private static String lastShareQuery = "";
    private static long shareHoverStart;
    private static long shareMenuLeaveAt;
    private static long lastLogRefresh;
    private static final long VIP_TTL_MS = 300_000L;   // 5 分钟
    /** 保存的登录凭证多久校验一次；失效时自动尝试 refresh token 续期。 */
    private static final long LOGIN_CHECK_TTL_MS = 300_000L;
    private static long lastLoginCheckAt;
    private static boolean loginChecking;
    /** 登录/退出时递增，用于丢弃旧的登录校验回调。 */
    private static int loginEpoch;
    private static float cachedTimeSlot = -1f;
    private static final float LOG_FONT_SCALE = 0.62f;
    private static final int LOG_LINES = 15;
    private static PlaylistSelectionHighlight playlistHighlight;
    private static PlaylistSelectionHighlight songHighlight;
    /** 自定义播放进度条（hover 时轨道连续加粗）。 */
    private static SeekBar seekBar;
    /** “正在播放”队列页的列表与队列版本。 */
    private static VirtualList<SongInfo> queueList;
    private static int shownQueueVersion = -1;
    /** 消息通知页的列表与消息版本。 */
    private static MessageListView messageList;
    private static int shownMessageVersion = -1;
    /** 通知按钮的悬浮提示；文本随消息和未读数量更新。 */
    private static Tooltip messageTooltip;
    /** 未读红点气泡及它的悬浮提示。 */
    private static MessageBadge messageBadge;
    private static Tooltip messageBadgeTooltip;
    // 跨窗口关闭记忆：选中的歌单和两个列表的滚动偏移。
    private static int rememberedPlaylist = -1;
    private static boolean pendingScrollRestore;
    /** 滑动距离占页面宽度的比例。 */
    private static final float PAGE_SLIDE_RATIO = 0.3f;
    private static String lastFilledPlaylist;
    private static float rememberedPlaylistScroll;
    private static float rememberedSongScroll;
    private static boolean restorePending;

    /** 让设置卡片保持在窗口中央。 */
    private static void placeSettingsCard() {
        UiElement card = find("settings-card");
        if (card == null || card.parent() == null) {
            return;
        }
        UiElement parent = card.parent();
        if (parent.width() <= 0f || parent.height() <= 0f) {
            return;
        }
        // 先测量尺寸：元素刚创建的那一帧还没有布局边界。
        card.measure(parent.width(), parent.height());
        float width = card.measuredWidth();
        float height = card.measuredHeight();
        if (width <= 0f || height <= 0f) {
            return;
        }
        var params = card.layoutParams();
        float left = (parent.width() - width) / 2f;
        float top = (parent.height() - height) / 2f;
        if (Math.abs(params.left - left) < 0.5f && Math.abs(params.top - top) < 0.5f) {
            return;
        }
        params.absolute = true;
        params.right = Float.NaN;
        params.bottom = Float.NaN;
        params.left = left;
        params.top = top;
        card.invalidateLayout();
    }

    /** 点亮某一行（定位播放中的歌曲时闪烁提示）。 */
    static void flashRow(String mid) {
        flashMid = mid;
        flashUntil = System.currentTimeMillis() + FLASH_DURATION;
    }

    /** 让当前可见的列表滚动到正在播放的行。 */
    public static void jumpToPlaying() {
        SongInfo current = MusicLibrary.get().controller().startedSong();
        if (current == null) {
            Toast.show("当前没有播放中的歌曲哦");
            return;
        }
        // 当前在“发现”页签，且歌曲位于本次推荐批次中。
        if (DISCOVER_TAB.peek() && discoverList != null && !DISCOVER_SONGS.isEmpty()) {
            int discoverIndex = DISCOVER_SONGS.indexOf(current);
            if (discoverIndex >= 0) {
                discoverList.select(discoverIndex);
                float rowHeight = discoverList.rowHeight();
                float target = discoverIndex * rowHeight
                        - (discoverList.height() - rowHeight) / 2f;
                discoverList.scrollTo(Math.max(0f,
                        Math.min(discoverList.maxScroll(), target)), true);
                flashMid = current.mid();
                flashUntil = System.currentTimeMillis() + FLASH_DURATION;
                discoverList.refresh();
                return;
            }
        }
        // 搜索界面：在搜索歌曲列表中定位。
        if (SearchPanel.searchMode().peek()) {
            if (SearchPanel.jumpToPlaying()) {
                return;
            }
            Toast.show("当前歌曲不在该列表中哦");
            return;
        }
        int index = -1;
        for (int i = 0; i < SONGS.size(); i++) {
            if (SONGS.get(i).mid().equals(current.mid())) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            Toast.show("当前歌曲不在该列表中哦");
            return;
        }
        if (songList == null) {
            return;
        }
        songList.select(index);
        float rowHeight = songList.rowHeight();
        float target = index * rowHeight - (songList.height() - rowHeight) / 2f;
        songList.scrollTo(Math.max(0f, Math.min(songList.maxScroll(), target)), true);
        flashMid = current.mid();
        flashUntil = System.currentTimeMillis() + FLASH_DURATION;
        songList.refresh();
    }

    public static Signal<Boolean> menuOpen() {
        return MENU_OPEN;
    }

    public static Signal<Boolean> loggedInSignal() {
        return LOGGED_IN;
    }

    /**
     * 定期校验保存的 QQ 音乐登录凭证。凭证失效时先尝试用 refresh token 续期，
     * 续期失败才退出登录并提示重新登录，避免界面一直显示“已登录”但接口已经没有权限。
     */
    public static void verifyStoredLogin() {
        if (!loggedIn() || loginChecking) {
            return;
        }
        long now = System.currentTimeMillis();
        if (lastLoginCheckAt > 0L && now - lastLoginCheckAt < LOGIN_CHECK_TTL_MS) {
            return;
        }
        loginChecking = true;
        lastLoginCheckAt = now;
        int epoch = loginEpoch;
        MusicLibrary library = MusicLibrary.get();
        boolean[] refreshed = {false};
        library.checkLoginValid()
                .thenCompose(valid -> {
                    if (valid) {
                        return CompletableFuture.completedFuture(Boolean.TRUE);
                    }
                    NanaMusicPlayer.LOGGER.info("[music] stored login invalid, trying to refresh");
                    return library.refreshLogin().thenApply(ok -> {
                        refreshed[0] = Boolean.TRUE.equals(ok);
                        return ok;
                    });
                })
                .whenComplete((valid, error) -> Minecraft.getInstance().execute(() -> {
                    if (epoch != loginEpoch) {
                        return;
                    }
                    loginChecking = false;
                    if (error != null) {
                        NanaMusicPlayer.LOGGER.warn("[music] login validation failed: {}",
                                error.getMessage());
                        return;
                    }
                    if (Boolean.TRUE.equals(valid)) {
                        if (refreshed[0]) {
                            NanaMusicPlayer.LOGGER.info("[music] stored login refreshed");
                            library.invalidateVipCache();
                            updateProfile();
                        }
                        return;
                    }
                    NanaMusicPlayer.LOGGER.warn("[music] stored login is invalid and cannot be refreshed");
                    logoutBecauseExpired();
                }));
    }

    /** 显示会员等级徽标：VIP / STAR / SVIP。 */
    private static void applyVip(String kind) {
        String value = kind == null ? "" : kind;
        VIP.set(!value.isEmpty());
        MusicRoomPanel.reportStatus();
        String label = switch (value) {
            case "svip" -> "SVIP";
            case "star" -> "STAR";
            case "vip" -> "VIP";
            default -> "";
        };
        setText("profile-vip", label);
    }

    public static Signal<Boolean> vip() {
        return VIP;
    }

    public static Signal<Boolean> followGameZoom() {
        return FOLLOW_GAME_ZOOM;
    }

    public static Signal<Boolean> songPreload() {
        return SONG_PRELOAD;
    }

    public static Signal<Boolean> millionPlaylistEnabled() {
        return MILLION_PLAYLIST_ENABLED;
    }

    public static Signal<Boolean> daily30PlaylistEnabled() {
        return DAILY30_PLAYLIST_ENABLED;
    }

    public static Signal<Boolean> mainPage() {
        return MAIN_PAGE;
    }

    /** 显示普通主列表，不修改房间页状态。 */
    static void showMainPageOnly() {
        MAIN_PAGE.set(true);
    }

    /** 显示发现/歌单列表（主页面）并隐藏房间页。 */
    public static void showMain() {
        SearchPanel.close();
        MAIN_PAGE.set(true);
        MusicRoomPanel.forgetPage();
    }

    /** 供 {@link MusicRoomPanel} 在打开房间页时隐藏主列表。 */
    static void setMainVisible(boolean visible) {
        MAIN_PAGE.set(visible);
    }

    public static Signal<Boolean> songMenuOpen() {
        return SONG_MENU_OPEN;
    }

    public static Signal<Boolean> shareMenuOpen() {
        return SHARE_MENU_OPEN;
    }

    public static Signal<Boolean> shareCardOpen() {
        return SHARE_CARD_OPEN;
    }

    public static Signal<String> shareQuery() {
        return SHARE_QUERY;
    }

    /** 在点击位置右侧打开歌曲行菜单（屏幕坐标）。 */
    public static void openSongMenu(float screenX, float screenY, SongInfo song,
                                    PlaylistInfo sourcePlaylist) {
        openSongMenu(screenX, screenY, song, sourcePlaylist, false);
    }

    /**
     * @param atCursor true 时菜单从点击位置向右下展开（右键），false 时贴“更多”按钮右侧
     */
    public static void openSongMenu(float screenX, float screenY, SongInfo song,
                                    PlaylistInfo sourcePlaylist, boolean atCursor) {
        songMenuSong = song;
        songMenuSource = sourcePlaylist;
        songMenuX = screenX;
        songMenuY = screenY;
        songMenuAtCursor = atCursor;
        closingSongMenu = false;
        resetShareSubmenu();
        clearListSelections();
        // 先量出尺寸并把位置写好，再让菜单可见：避免首帧用旧坐标绘制后跳一下。
        placeSongMenu();
        UiElement roomAdd = find("song-menu-room-add");
        if (roomAdd != null) {
            roomAdd.setVisible(MusicRoomPanel.isMember() && MusicRoomPanel.canAddSongs()
                    && !MusicRoomPanel.isShowingRoomSongs());
        }
        UiElement roomRemove = find("song-menu-room-remove");
        if (roomRemove != null) {
            roomRemove.setVisible(MusicRoomPanel.isShowingRoomSongs()
                    && MusicRoomPanel.canAddSongs());
        }
        UiElement addLabel = find("song-menu-add-label");
        if (addLabel instanceof Label label) {
            label.setStyle(label.inlineStyle().toBuilder()
                    .set(Styles.TEXT_COLOR, loggedIn() ? TEXT_COLOR : 0xFFB9B9B9)
                    .build());
        }
        updateRemoveRow();
        SONG_MENU_OPEN.set(true);
        MusicLibrary.get().createdPlaylists().thenAccept(list -> Minecraft.getInstance().execute(() -> {
            CREATED_PLAYLISTS.clear();
            CREATED_PLAYLISTS.addAll(list == null ? List.of() : list);
            if (SONG_MENU_OPEN.peek()) {
                updateRemoveRow();
            }
        }));
        UiElement card = find("song-menu");
        if (card != null) {
            card.stopAnimations();
            card.animate(Styles.OPACITY).from(0f).to(1f).duration(0.14f).ease(Easing.OUT_CUBIC).play();
            card.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.14f).ease(Easing.OUT_BACK).play();
        }
    }

    /** 右键点击歌曲行：在点击位置右下角打开行菜单。返回是否命中某一行。 */
    static boolean openSongMenuAtRow(float screenX, float screenY) {
        // 右键菜单的页面条件：主界面、搜索页，或音乐房间的大厅 / 房间详情页。
        boolean onMainPage = MAIN_PAGE.peek();
        boolean onSearchPage = SearchPanel.searchMode().peek();
        boolean onRoomPage = MusicRoomPanel.lobbyOpen().peek()
                || MusicRoomPanel.roomOpen().peek();
        if (!onMainPage && !onSearchPage && !onRoomPage) {
            return false;
        }
        // 任何弹窗 / 浮层打开时都不触发（房间卡片也算）。
        if (hasBlockingOverlay()) {
            return false;
        }
        if (SearchPanel.searchMode().peek()) {
            SongInfo song = SearchPanel.songAt(screenX, screenY);
            if (song != null) {
                openSongMenu(screenX, screenY, song, SearchPanel.sourcePlaylist(), true);
                return true;
            }
            return false;
        }
        // 「发现」页左侧是独立的 discoverList；没命中时继续落到右侧主歌曲列表。
        // 注意要确认整条父链可见：房间大厅打开时列表只是被父容器隐藏，旧坐标仍在，会误命中。
        if (DISCOVER_TAB.peek() && discoverList != null && visibleInTree(discoverList)) {
            int discoverIndex = rowIndexAt(discoverList, DISCOVER_SONGS, screenX, screenY);
            if (discoverIndex >= 0) {
                openSongMenu(screenX, screenY, DISCOVER_SONGS.get(discoverIndex), null, true);
                return true;
            }
        }
        if (songList != null && visibleInTree(songList)) {
            int index = rowIndexAt(songList, SONGS, screenX, screenY);
            if (index >= 0) {
                openSongMenu(screenX, screenY, SONGS.get(index), currentPlaylist(), true);
                return true;
            }
        }
        return false;
    }

    /** 元素自身及所有父级都可见（房间页打开时主列表只是被父容器隐藏）。 */
    private static boolean visibleInTree(UiElement element) {
        for (UiElement current = element; current != null; current = current.parent()) {
            if (!current.isVisible()) {
                return false;
            }
        }
        return true;
    }

    /** 某个屏幕坐标落在列表的哪一行；不在列表上返回 -1。 */
    private static int rowIndexAt(VirtualList<SongInfo> list, List<SongInfo> songs,
                                  float screenX, float screenY) {
        if (list == null || songs.isEmpty()) {
            return -1;
        }
        float localX = screenX - list.screenX();
        float localY = screenY - list.screenY();
        if (localX < 0f || localX >= list.width()
                || localY < 0f || localY >= list.height()) {
            return -1;
        }
        float y = localY - list.padding().top() + list.scrollOffset();
        int index = (int) Math.floor(y / list.rowHeight());
        return index >= 0 && index < songs.size() ? index : -1;
    }

    /** 使用统一的淡出动画关闭歌曲行菜单。 */
    public static void closeSongMenu() {
        if (!SONG_MENU_OPEN.peek() || closingSongMenu) {
            return;
        }
        closingSongMenu = true;
        shareHoverStart = 0L;
        shareMenuLeaveAt = 0L;
        hideShareSubmenu();
        UiElement card = find("song-menu");
        if (card == null) {
            SONG_MENU_OPEN.set(false);
            closingSongMenu = false;
            return;
        }
        card.stopAnimations();
        card.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        card.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    SONG_MENU_OPEN.set(false);
                    closingSongMenu = false;
                    card.stopAnimations();
                    card.clearAnimatedStyle(Styles.OPACITY);
                    card.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    /** 立即隐藏歌曲行菜单（关闭窗口时使用）。 */
    public static void resetSongMenu() {
        SONG_MENU_OPEN.set(false);
        ADD_TO_PLAYLIST_OPEN.set(false);
        closingSongMenu = false;
        resetShareSubmenu();
        UiElement card = find("song-menu");
        if (card != null) {
            card.stopAnimations();
            card.clearAnimatedStyle(Styles.OPACITY);
            card.clearAnimatedStyle(Styles.SCALE);
        }
    }

    /** 每帧处理「分享」行的 0.5 秒悬停打开与离开后的延迟关闭。 */
    private static void tickShareMenu() {
        if (!SONG_MENU_OPEN.peek() || closingSongMenu) {
            hideShareSubmenu();
            shareHoverStart = 0L;
            shareMenuLeaveAt = 0L;
            return;
        }
        if (closingShareMenu) {
            return;
        }
        UiElement shareRow = find("song-menu-share");
        UiElement submenu = find("song-share-menu");
        boolean overShare = shareRow != null && shareRow.hasState(State.HOVERED);
        boolean overSubmenu = SHARE_MENU_OPEN.peek() && submenu != null
                && submenu.hasState(State.HOVERED);
        long now = System.currentTimeMillis();
        if (SHARE_MENU_OPEN.peek()) {
            placeShareSubmenu();
            if (overShare || overSubmenu) {
                shareMenuLeaveAt = 0L;
            } else if (shareMenuLeaveAt == 0L) {
                shareMenuLeaveAt = now;
            } else if (now - shareMenuLeaveAt >= SHARE_CLOSE_GRACE_MS) {
                hideShareSubmenu();
                shareHoverStart = 0L;
            }
            return;
        }
        shareMenuLeaveAt = 0L;
        if (!overShare) {
            shareHoverStart = 0L;
            return;
        }
        if (shareHoverStart == 0L) {
            shareHoverStart = now;
        }
        if (now - shareHoverStart >= SHARE_HOVER_MS) {
            showShareSubmenu();
        }
    }

    /** 手动点击歌曲菜单的「分享」行：直接展开子菜单。 */
    public static void openShareMenuFromClick() {
        if (!SONG_MENU_OPEN.peek() || closingSongMenu || closingShareMenu) {
            return;
        }
        shareHoverStart = 0L;
        showShareSubmenu();
    }

    /** 展开分享子菜单并播放出现动画。 */
    private static void showShareSubmenu() {
        if (!SONG_MENU_OPEN.peek() || closingSongMenu || closingShareMenu
                || SHARE_MENU_OPEN.peek()) {
            return;
        }
        SHARE_MENU_OPEN.set(true);
        shareMenuLeaveAt = 0L;
        placeShareSubmenu();
        UiElement submenu = find("song-share-menu");
        if (submenu == null) {
            return;
        }
        submenu.stopAnimations();
        submenu.animate(Styles.OPACITY).from(0f).to(1f).duration(0.14f).ease(Easing.OUT_CUBIC).play();
        submenu.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.14f).ease(Easing.OUT_BACK).play();
    }

    /** 播放分享子菜单的消失动画，结束后再隐藏。 */
    private static void hideShareSubmenu() {
        if (!SHARE_MENU_OPEN.peek() || closingShareMenu) {
            return;
        }
        closingShareMenu = true;
        UiElement submenu = find("song-share-menu");
        if (submenu == null) {
            SHARE_MENU_OPEN.set(false);
            closingShareMenu = false;
            return;
        }
        submenu.stopAnimations();
        submenu.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        submenu.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    SHARE_MENU_OPEN.set(false);
                    closingShareMenu = false;
                    shareHoverStart = 0L;
                    shareMenuLeaveAt = 0L;
                    submenu.stopAnimations();
                    submenu.clearAnimatedStyle(Styles.OPACITY);
                    submenu.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    /** 立即隐藏并重置分享子菜单（切换歌曲菜单 / 关闭窗口时使用）。 */
    private static void resetShareSubmenu() {
        SHARE_MENU_OPEN.set(false);
        closingShareMenu = false;
        shareHoverStart = 0L;
        shareMenuLeaveAt = 0L;
        UiElement submenu = find("song-share-menu");
        if (submenu != null) {
            submenu.stopAnimations();
            submenu.clearAnimatedStyle(Styles.OPACITY);
            submenu.clearAnimatedStyle(Styles.SCALE);
        }
    }

    /**
     * 把分享子菜单贴在歌曲菜单右侧并顶部对齐；右侧空间不足时翻到左侧，
     * 这里用整个屏幕的右边缘判断，子菜单可以超出播放器窗口但不能超出屏幕。
     */
    private static void placeShareSubmenu() {
        UiElement submenu = find("song-share-menu");
        UiElement menu = find("song-menu");
        if (submenu == null || menu == null || submenu.parent() == null) {
            return;
        }
        UiElement parent = submenu.parent();
        if (parent.width() <= 0f || parent.height() <= 0f) {
            return;
        }
        submenu.measure(parent.width(), parent.height());
        float width = submenu.measuredWidth() > 0f ? submenu.measuredWidth() : 60f;
        float height = submenu.measuredHeight() > 0f ? submenu.measuredHeight() : 30f;
        float parentScreenX = parent.screenX();
        float screenWidth = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        float menuLeft = menu.screenX() - parentScreenX;
        float menuWidth = menu.width() > 0f ? menu.width() : 60f;
        float left = menuLeft + menuWidth + 2f;
        if (parentScreenX + left + width > screenWidth - 2f) {
            left = menuLeft - width - 2f;
        }
        if (parentScreenX + left < 2f) {
            left = 2f - parentScreenX;
        }
        float top = menu.screenY() - parent.screenY();
        if (top + height > parent.height() - 2f) {
            top = Math.max(2f, parent.height() - height - 2f);
        }
        if (top < 2f) {
            top = 2f;
        }
        var params = submenu.layoutParams();
        if (Math.abs(params.left - left) > 0.5f || Math.abs(params.top - top) > 0.5f) {
            params.absolute = true;
            params.right = Float.NaN;
            params.bottom = Float.NaN;
            params.left = left;
            params.top = top;
            submenu.invalidateLayout();
        }
    }

    /** 从分享子菜单进入「分享给玩家」：关闭原菜单并打开选人卡片。 */
    public static void openShareCard() {
        if (songMenuSong == null) {
            return;
        }
        if (SHARE_CARD_OPEN.peek() && !closingShareCard) {
            return;
        }
        shareSong = songMenuSong;
        resetSongMenu();
        SHARE_QUERY.set("");
        lastShareQuery = "";
        shareSelected = null;
        SHARE_PLAYERS.clear();
        sharePlayersLoaded = false;
        closingShareCard = false;
        ensureShareList();
        if (shareList != null) {
            shareList.items(List.of());
            shareList.emptyText("正在加载玩家…");
            shareList.scrollTo(0f, false);
            shareList.refresh();
        }
        updateShareConfirm();
        placeShareCard();
        SHARE_CARD_OPEN.set(true);
        UiElement card = find("share-card");
        if (card != null) {
            card.stopAnimations();
            card.animate(Styles.OPACITY).from(0f).to(1f).duration(0.16f).ease(Easing.OUT_CUBIC).play();
            card.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.16f).ease(Easing.OUT_BACK).play();
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && minecraft.getConnection() != null) {
            PacketDistributor.sendToServer(new Payloads.RequestSharePlayers());
        } else {
            sharePlayersLoaded = true;
            applyShareFilter();
        }
    }

    /** 关闭「分享给玩家」卡片；取消和确定都会走这里。 */
    public static void closeShareCard() {
        if (!SHARE_CARD_OPEN.peek() || closingShareCard) {
            return;
        }
        closingShareCard = true;
        UiElement card = find("share-card");
        if (card == null) {
            SHARE_CARD_OPEN.set(false);
            closingShareCard = false;
            return;
        }
        card.stopAnimations();
        card.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        card.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    SHARE_CARD_OPEN.set(false);
                    closingShareCard = false;
                    shareSelected = null;
                    shareSong = null;
                    card.stopAnimations();
                    card.clearAnimatedStyle(Styles.OPACITY);
                    card.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    /** 确定分享给选中玩家，发给服务端后再关闭卡片。 */
    public static void confirmShare() {
        if (closingShareCard || shareSelected == null || shareSong == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.getConnection() == null) {
            Toast.show("当前不在服务器中");
            return;
        }
        PacketDistributor.sendToServer(new Payloads.ShareSongToPlayer(shareSelected,
                shareEntry(shareSong)));
        closeShareCard();
    }

    /** 分享到服务器：发送后关闭菜单，发送者自己也会收到一条确认消息。 */
    public static void shareSongToServer() {
        SongInfo song = songMenuSong;
        if (song == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.getConnection() == null) {
            Toast.show("当前不在服务器中");
            resetSongMenu();
            return;
        }
        PacketDistributor.sendToServer(new Payloads.ShareSongToServer(shareEntry(song)));
        resetSongMenu();
    }

    private static void placeShareCard() {
        UiElement card = find("share-card");
        if (card == null || card.parent() == null) {
            return;
        }
        UiElement parent = card.parent();
        if (parent.width() <= 0f || parent.height() <= 0f) {
            return;
        }
        card.measure(parent.width(), parent.height());
        float width = card.measuredWidth() > 0f ? card.measuredWidth() : parent.width() * 0.4f;
        float height = card.measuredHeight() > 0f ? card.measuredHeight() : 180f;
        var params = card.layoutParams();
        float left = (parent.width() - width) / 2f;
        float top = (parent.height() - height) / 2f;
        if (Math.abs(params.left - left) > 0.5f || Math.abs(params.top - top) > 0.5f) {
            params.absolute = true;
            params.right = Float.NaN;
            params.bottom = Float.NaN;
            params.left = left;
            params.top = top;
            card.invalidateLayout();
        }
    }

    private static void ensureShareList() {
        if (shareList != null) {
            return;
        }
        UiElement host = find("share-list-host");
        if (host == null) {
            return;
        }
        shareList = new VirtualList<>(SHARE_ROW_HEIGHT, PlayerWindow::paintShareRow);
        shareList.width(Dim.FILL);
        shareList.height(Dim.FILL);
        shareList.grow(1f);
        shareList.zebra(false);
        shareList.rowChrome(false);
        shareList.emptyText("正在加载玩家…");
        shareList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f));
        shareList.onActivate(PlayerWindow::toggleShareSelection);
        shareList.activateOnClick(true);
        shareList.items(List.of());
        host.addChild(shareList);
    }

    private static void tickShareQuery() {
        String query = SHARE_QUERY.peek();
        if (query == null) {
            query = "";
        }
        if (!query.equals(lastShareQuery)) {
            lastShareQuery = query;
            applyShareFilter();
        }
    }

    private static void applyShareFilter() {
        String raw = SHARE_QUERY.peek();
        String needle = raw == null ? "" : raw.trim().toLowerCase(java.util.Locale.ROOT);
        List<Payloads.ShareTarget> filtered = new ArrayList<>();
        for (Payloads.ShareTarget player : SHARE_PLAYERS) {
            String name = player.name() == null ? "" : player.name();
            if (needle.isEmpty()
                    || name.toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                filtered.add(player);
            }
        }
        if (shareSelected != null && filtered.stream()
                .noneMatch(player -> shareSelected.equals(player.id()))) {
            shareSelected = null;
        }
        if (shareList != null) {
            shareList.items(filtered);
            shareList.emptyText(!sharePlayersLoaded ? "正在加载玩家…"
                    : SHARE_PLAYERS.isEmpty() ? "没有可分享的玩家" : "没有匹配的玩家");
            shareList.scrollTo(0f, false);
            shareList.refresh();
        }
        updateShareConfirm();
    }

    private static void toggleShareSelection(Payloads.ShareTarget player) {
        if (player == null || player.id() == null) {
            return;
        }
        shareSelected = player.id().equals(shareSelected) ? null : player.id();
        if (shareList != null) {
            shareList.refresh();
        }
        updateShareConfirm();
    }

    private static void updateShareConfirm() {
        UiElement confirm = find("share-confirm");
        if (confirm != null) {
            confirm.setEnabled(shareSelected != null);
        }
    }

    private static void paintShareRow(Canvas canvas, Payloads.ShareTarget player, int index,
                                      float x, float y, float w, float h,
                                      VirtualList.RowState row) {
        boolean selected = player.id() != null && player.id().equals(shareSelected);
        if (selected) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(5f),
                    Brush.solid(Color.withAlpha(accentColor(), 0x29)));
        } else if (row.hovered()) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(5f), Brush.solid(ROW_HOVER));
        }
        TextMetrics metrics = canvas.textMetrics();
        String name = player.name() == null ? "" : player.name();
        String label = fit(metrics, name, Math.max(10f, (w - 12f) / SHARE_FONT));
        float line = metrics.lineHeight() * SHARE_FONT;
        canvas.save();
        canvas.translate(x + 6f, y + (h - line) / 2f);
        canvas.scale(SHARE_FONT, SHARE_FONT);
        canvas.drawText(label, 0f, 0f, TEXT_COLOR, false);
        canvas.restore();
    }

    private static Payloads.RoomSongEntry shareEntry(SongInfo song) {
        return new Payloads.RoomSongEntry(song.mid(), song.title(), song.artist(),
                song.album(), song.coverUrl(), song.durationSeconds(), song.vipOnly());
    }

    private static String shareSongLabel(Payloads.RoomSongEntry song) {
        if (song == null) {
            return "《未知歌曲》";
        }
        String title = song.title() == null ? "" : song.title().trim();
        if (title.isEmpty()) {
            title = "未知歌曲";
        }
        String artist = song.artist() == null ? "" : song.artist().trim();
        return artist.isEmpty() ? "《" + title + "》" : "《" + title + "》 - " + artist;
    }

    private static void showShareToast(boolean success, String title, String body) {
        io.github.ssbaxys.lumina.hud.Toast toast = success
                ? io.github.ssbaxys.lumina.hud.Toast.success(title, body)
                : io.github.ssbaxys.lumina.hud.Toast.info(title, body);
        io.github.ssbaxys.lumina.hud.Hud.get().toasts().show(toast);
    }

    /** 服务端返回的定向分享结果：只弹 Lumina 通知，不写入消息中心。 */
    public static void onShareResult(Payloads.ShareResult result) {
        if (result == null) {
            return;
        }
        String message = result.message() == null ? "" : result.message();
        if (result.success()) {
            showShareToast(true, "分享成功", message);
        } else {
            io.github.ssbaxys.lumina.hud.Hud.get().toasts().show(
                    io.github.ssbaxys.lumina.hud.Toast.error("分享失败",
                            message.isEmpty() ? "分享失败" : message));
        }
    }

    /** 服务端下发的可分享玩家列表。 */
    public static void onSharePlayers(List<Payloads.ShareTarget> players) {
        SHARE_PLAYERS.clear();
        if (players != null) {
            for (Payloads.ShareTarget player : players) {
                if (player != null && player.id() != null) {
                    SHARE_PLAYERS.add(player);
                }
            }
        }
        sharePlayersLoaded = true;
        if (SHARE_CARD_OPEN.peek() && !closingShareCard) {
            applyShareFilter();
        }
    }

    /** 收到歌曲分享：他人分享写入消息中心，发送者自身只显示成功提示；两者都在右上角用 Lumina HUD 展示。 */
    public static void onSongShare(Payloads.SongShare share) {
        if (share == null) {
            return;
        }
        String label = shareSongLabel(share.song());
        String from = share.fromName() == null || share.fromName().isBlank()
                ? "某位玩家" : share.fromName().trim();
        String info;
        if (share.serverWide() && share.fromSelf()) {
            // 发送者只收到成功提示，不把自己的分享写进消息列表。
            showShareToast(true, "分享成功", "已向服务器分享歌曲：" + label);
            return;
        } else if (share.serverWide()) {
            info = "玩家「" + from + "」向服务器分享了歌曲";
            showShareToast(false, "收到歌曲分享", info + "：" + label);
        } else {
            info = "玩家「" + from + "」向你分享了歌曲";
            showShareToast(false, "收到歌曲分享", info + "：" + label);
        }
        Payloads.RoomSongEntry shared = share.song();
        SongInfo song = shared == null ? null : new SongInfo(
                shared.mid(), shared.title(), shared.artist(), shared.album(),
                shared.durationSeconds(), shared.cover(), shared.vipOnly());
        MessageCenter.addSong("歌曲分享", info, song);
    }

    public static Signal<Boolean> addToPlaylistOpen() {
        return ADD_TO_PLAYLIST_OPEN;
    }

    /** 打开“选择歌单”卡片（仅自己的歌单；需要登录）。 */
    public static void openAddToPlaylist() {
        if (!loggedIn()) {
            Toast.show("需要登录才可以用哦");
            return;
        }
        if (songMenuSong == null) {
            return;
        }
        resetSongMenu();
        closingAddToPlaylist = false;
        placeAddToPlaylistCard();
        ADD_TO_PLAYLIST_OPEN.set(true);
        ensureAddToPlaylistList();
        UiElement card = find("add-to-playlist-card");
        if (card != null) {
            card.stopAnimations();
            card.animate(Styles.OPACITY).from(0f).to(1f).duration(0.16f).ease(Easing.OUT_CUBIC).play();
            card.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.16f).ease(Easing.OUT_BACK).play();
        }
        loadCreatedPlaylists();
    }

    public static void closeAddToPlaylist() {
        if (!ADD_TO_PLAYLIST_OPEN.peek() || closingAddToPlaylist) {
            return;
        }
        closingAddToPlaylist = true;
        UiElement card = find("add-to-playlist-card");
        if (card == null) {
            ADD_TO_PLAYLIST_OPEN.set(false);
            closingAddToPlaylist = false;
            return;
        }
        card.stopAnimations();
        card.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        card.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    ADD_TO_PLAYLIST_OPEN.set(false);
                    closingAddToPlaylist = false;
                    card.stopAnimations();
                    card.clearAnimatedStyle(Styles.OPACITY);
                    card.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    private static void ensureAddToPlaylistList() {
        UiElement host = find("add-to-playlist-host");
        if (host == null || addToPlaylistList != null) {
            return;
        }
        addToPlaylistList = new VirtualList<>(PICKER_ROW_HEIGHT, PlayerWindow::paintPickerRow);
        addToPlaylistList.width(Dim.FILL);
        addToPlaylistList.height(Dim.FILL);
        addToPlaylistList.grow(1f);
        addToPlaylistList.zebra(false);
        addToPlaylistList.rowChrome(false);
        addToPlaylistList.emptyText("还没有创建的歌单");
        // 列表默认会绘制自己的背景；这里改为透明以保留卡片底色。
        addToPlaylistList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f));
        addToPlaylistList.onActivate(PlayerWindow::addSongToPlaylist);
        addToPlaylistList.activateOnClick(true);
        addToPlaylistList.items(CREATED_PLAYLISTS);
        host.addChild(addToPlaylistList);
    }

    private static void loadCreatedPlaylists() {
        MusicLibrary.get().createdPlaylists().thenAccept(list -> Minecraft.getInstance().execute(() -> {
            CREATED_PLAYLISTS.clear();
            CREATED_PLAYLISTS.addAll(list == null ? List.of() : list);
            if (addToPlaylistList != null) {
                addToPlaylistList.items(CREATED_PLAYLISTS);
                addToPlaylistList.emptyText("还没有创建的歌单");
                addToPlaylistList.refresh();
            }
        }));
    }

    private static PlaylistInfo playlistNamed(String name) {
        PlaylistInfo current = currentPlaylist();
        if (current != null && current.name().equals(name)) {
            return current;
        }
        for (PlaylistInfo entry : PLAYLISTS) {
            if (entry.name().equals(name)) {
                return entry;
            }
        }
        return null;
    }

    /** 添加/移除歌曲后同步侧边栏的歌曲数量（以 dirid 匹配歌单）。 */
    private static void adjustPlaylistCount(String playlistId, int delta) {
        if (playlistId == null || playlistId.isBlank()) {
            return;
        }
        Integer updatedCount = null;
        for (int i = 0; i < PLAYLISTS.size(); i++) {
            PlaylistInfo entry = PLAYLISTS.get(i);
            if (playlistId.equals(entry.id())) {
                PlaylistInfo updated = withSongCount(entry, entry.songCount() + delta);
                PLAYLISTS.set(i, updated);
                if (updatedCount == null) {
                    updatedCount = updated.songCount();
                }
            }
        }
        for (int i = 0; i < CREATED_PLAYLISTS.size(); i++) {
            PlaylistInfo entry = CREATED_PLAYLISTS.get(i);
            if (playlistId.equals(entry.id())) {
                PlaylistInfo updated = withSongCount(entry, entry.songCount() + delta);
                CREATED_PLAYLISTS.set(i, updated);
                if (updatedCount == null) {
                    updatedCount = updated.songCount();
                }
            }
        }
        // 同时更新缓存的来源列表，避免后续重建时显示旧数量。
        lastPlaylists = lastPlaylists.stream()
                .map(entry -> playlistId.equals(entry.id())
                        ? withSongCount(entry, entry.songCount() + delta) : entry)
                .toList();
        if (updatedCount == null) {
            for (PlaylistInfo entry : lastPlaylists) {
                if (playlistId.equals(entry.id())) {
                    updatedCount = entry.songCount();
                    break;
                }
            }
        }
        // 同步到 MusicLibrary 的内存和磁盘歌单缓存，避免重新打开界面或刷新后数量回退。
        if (updatedCount != null) {
            MusicLibrary.get().setPlaylistSongCount(playlistId, updatedCount);
        }
        refreshLists();
    }

    private static PlaylistInfo withSongCount(PlaylistInfo playlist, int count) {
        return new PlaylistInfo(playlist.id(), playlist.name(), playlist.subtitle(),
                Math.max(0, count), playlist.coverUrl(), playlist.detailId());
    }

    /** 尽量取到某歌单的歌曲列表：优先当前已打开的列表，否则读取磁盘缓存。 */
    private static List<SongInfo> songsOfPlaylist(PlaylistInfo playlist) {
        if (playlist == null) {
            return null;
        }
        PlaylistInfo current = currentPlaylist();
        if (current != null && current.name().equals(playlist.name())) {
            return SONGS;
        }
        List<SongInfo> cached = MusicLibrary.get().cachedSongs(playlist.id());
        if (cached != null) {
            return cached;
        }
        for (PlaylistInfo entry : PLAYLISTS) {
            if (entry.name().equals(playlist.name())) {
                return MusicLibrary.get().cachedSongs(entry.id());
            }
        }
        return null;
    }

    private static void addSongToPlaylist(PlaylistInfo playlist) {
        SongInfo song = songMenuSong;
        if (song == null || playlist == null) {
            return;
        }
        int dirid;
        try {
            dirid = Integer.parseInt(playlist.id());
        } catch (NumberFormatException error) {
            Toast.show("这个歌单不能添加歌曲哦");
            return;
        }
        String addKey = dirid + "|" + song.mid();
        List<SongInfo> already = songsOfPlaylist(playlist);
        boolean duplicate = RECENT_ADDS.contains(addKey)
                || (already != null && already.stream().anyMatch(s -> s.mid().equals(song.mid())));
        if (duplicate) {
            Toast.show("请勿重复添加哦");
            closeAddToPlaylist();
            return;
        }
        String name = playlist.name();
        MusicLibrary.get().addSongToPlaylist(song.mid(), dirid).thenAccept(ok ->
                Minecraft.getInstance().execute(() -> {
                    Toast.show(ok ? "已添加到「" + name + "」" : "添加失败，请稍后再试");
                    if (ok) {
                        RECENT_ADDS.add(addKey);
                        // 同步本地缓存，使下次的重复检查依然有效。
                        // 使用 detailId（disstid）：这是界面读取缓存时使用的键。
                        PlaylistInfo entry = playlistNamed(name);
                        if (entry != null) {
                            MusicLibrary.get().rememberSongInPlaylist(entry.detailIdOrId(), song);
                            adjustPlaylistCount(entry.id(), 1);
                        }
                    }
                    closeAddToPlaylist();
                }));
    }

    /**
     * 菜单「添加歌曲到播放队列」：插到当前播放歌曲的下一首。
     * 非房间环境直接操作本地队列；房间房主且本地队列为播放源时同理。
     * 房间队员（或房主正在使用房间歌曲队列时）不能绕过房间权限/审批，走 AddRoomSong，
     * 由服务端把歌曲插到当前歌曲之后（需要审批时在审批通过时插入）。
     */
    public static void addCurrentSongToQueue() {
        if (songMenuSong == null) {
            return;
        }
        SongInfo song = songMenuSong;
        var controller = MusicLibrary.get().controller();
        if (MusicRoomPanel.isMember()) {
            // 房主的本地队列是房间播放源：直接插到当前歌曲后面。
            // 非房主（以及房主使用 __room__ 队列）的播放队列就是房间歌曲列表，必须走房间加歌流程。
            boolean hostLocalQueue = MusicRoomPanel.isMyRoomHost()
                    && !"__room__".equals(controller.currentPlaylistId());
            if (!hostLocalQueue) {
                if (!MusicRoomPanel.canAddSongs()) {
                    Toast.show("你没有添加歌曲的权限哦");
                    resetSongMenu();
                    return;
                }
                boolean alreadyInRoom = MusicRoomPanel.roomSongs().stream()
                        .anyMatch(roomSong -> roomSong.mid().equals(song.mid()));
                if (alreadyInRoom) {
                    Toast.show("这首歌已经在房间列表里了");
                    resetSongMenu();
                    return;
                }
                SongInfo current = controller.currentSong();
                String afterMid = current == null ? "" : current.mid();
                boolean approval = MusicRoomPanel.roomAddNeedsApproval();
                MusicRoomPanel.addSongToRoom(song, afterMid);
                Toast.show(approval ? "已提交房主审批啦" : "已添加到房间歌曲队列");
                resetSongMenu();
                return;
            }
        }
        if (controller.queueContains(song.mid())) {
            boolean moved = controller.moveAfterCurrent(song.mid());
            Toast.show(moved ? "添加成功" : "已经添加过啦");
            resetSongMenu();
            return;
        }
        controller.insertAfterCurrent(song, false);
        Toast.show("添加成功");
        resetSongMenu();
    }

    /** 菜单操作：把点击的歌曲加入房间歌单。 */
    public static void addCurrentSongToRoom() {
        if (songMenuSong == null) {
            return;
        }
        if (!MusicRoomPanel.isMember()) {
            Toast.show("加入房间后才能添加歌曲哦");
            return;
        }
        if (!MusicRoomPanel.canAddSongs()) {
            Toast.show("你没有添加歌曲的权限哦");
            resetSongMenu();
            return;
        }
        if (MusicRoomPanel.roomSongs().contains(songMenuSong)) {
            Toast.show("这首歌已经在房间列表里了");
            resetSongMenu();
            return;
        }
        boolean approval = MusicRoomPanel.roomAddNeedsApproval();
        MusicRoomPanel.addSongToRoom(songMenuSong);
        Toast.show(approval ? "已提交房主审批啦" : "已添加到房间歌曲列表");
        resetSongMenu();
    }

    /** 菜单操作：把点击的歌曲从房间歌单中移除。 */
    public static void removeCurrentSongFromRoom() {
        if (songMenuSong == null) {
            return;
        }
        if (!MusicRoomPanel.isShowingRoomSongs()) {
            return;
        }
        MusicRoomPanel.removeSongFromRoom(songMenuSong);
        resetSongMenu();
    }

    /** 让选择卡片保持居中（与搜索卡片的做法相同）。 */
    private static void placeAddToPlaylistCard() {
        UiElement card = find("add-to-playlist-card");
        if (card == null || card.parent() == null) {
            return;
        }
        UiElement parent = card.parent();
        if (parent.width() <= 0f || parent.height() <= 0f) {
            return;
        }
        card.measure(parent.width(), parent.height());
        float width = card.measuredWidth() > 0f ? card.measuredWidth() : parent.width() * 0.6f;
        float height = card.measuredHeight() > 0f ? card.measuredHeight() : parent.height() * 0.62f;
        var params = card.layoutParams();
        float left = (parent.width() - width) / 2f;
        float top = (parent.height() - height) / 2f;
        if (Math.abs(params.left - left) < 0.5f && Math.abs(params.top - top) < 0.5f) {
            return;
        }
        params.absolute = true;
        params.right = Float.NaN;
        params.bottom = Float.NaN;
        params.left = left;
        params.top = top;
        card.invalidateLayout();
    }

    /** 歌单选择器中的一行。 */
    private static void paintPickerRow(Canvas canvas, PlaylistInfo playlist, int index,
                                       float x, float y, float w, float h,
                                       VirtualList.RowState row) {
        if (row.hovered()) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(4f), Brush.solid(ROW_HOVER));
        }
        float cover = 18f;
        float coverX = x + 6f;
        float coverY = y + (h - cover) / 2f;
        drawCover(canvas, playlist.coverUrl(), coverX, coverY, cover);
        TextMetrics metrics = canvas.textMetrics();
        float textX = coverX + cover + 5f;
        float line = metrics.lineHeight() * ROW_FONT;
        canvas.save();
        canvas.translate(textX, y + (h - line) / 2f);
        canvas.scale(ROW_FONT, ROW_FONT);
        canvas.drawText(fit(metrics, playlist.name(), (x + w - 8f - textX) / ROW_FONT),
                0f, 0f, TEXT_COLOR, false);
        canvas.restore();
    }

    /** 仅当歌曲来自账号自己创建的歌单时才显示“从歌单移除”。 */
    private static void updateRemoveRow() {
        UiElement row = find("song-menu-remove");
        if (row == null) {
            return;
        }
        // 只有从账号自己的歌单打开的歌曲才能移除；
        // 推荐/搜索结果没有歌单上下文。
        PlaylistInfo created = matchCreatedPlaylist(songMenuSource);
        // 房间歌单不属于账号自己的歌单：在房间歌曲列表里不提供“从歌单移除”。
        boolean removable = loggedIn() && created != null && !isRoomSongsShown();
        row.setVisible(removable);
        removePlaylist = created;
    }

    private static PlaylistInfo currentPlaylist() {
        return selectedIndex >= 0 && selectedIndex < PLAYLISTS.size()
                ? PLAYLISTS.get(selectedIndex) : null;
    }

    /** 返回与侧边栏条目匹配（按 id 或名称）的自建歌单，未找到则返回 null。 */
    private static PlaylistInfo matchCreatedPlaylist(PlaylistInfo playlist) {
        if (playlist == null) {
            return null;
        }
        for (PlaylistInfo created : CREATED_PLAYLISTS) {
            if (created.id().equals(playlist.id())
                    || created.name().equals(playlist.name())) {
                return created;
            }
        }
        return null;
    }

    /** 把当前歌曲从它来源的歌单中移除。 */
    public static void removeFromPlaylist() {
        PlaylistInfo playlist = removePlaylist;
        SongInfo song = songMenuSong;
        if (playlist == null || song == null) {
            return;
        }
        int dirid;
        try {
            dirid = Integer.parseInt(playlist.id());
        } catch (NumberFormatException error) {
            Toast.show("这个歌单不能删除歌曲哦");
            return;
        }
        String name = playlist.name();
        resetSongMenu();
        MusicLibrary.get().delSongFromPlaylist(song.mid(), dirid).thenAccept(ok ->
                Minecraft.getInstance().execute(() -> {
                    Toast.show(ok ? "已从「" + name + "」删除" : "删除失败，请稍后再试");
                    if (!ok) {
                        return;
                    }
                    // 直接从可见列表中删除该行（无需重新请求）。
                    PlaylistInfo current = currentPlaylist();
                    if (current != null && (current.name().equals(name)
                            || current.id().equals(playlist.id()))) {
                        List<SongInfo> updated = new ArrayList<>(SONGS.size());
                        for (SongInfo entry : SONGS) {
                            if (!entry.mid().equals(song.mid())) {
                                updated.add(entry);
                            }
                        }
                        fillSongs(current, updated);
                    }
                    PlaylistInfo cacheEntry = playlistNamed(name);
                    if (cacheEntry != null) {
                        // detailId（disstid）是磁盘缓存的键；dirid 只用于写入接口。
                        MusicLibrary.get().forgetSongInPlaylist(cacheEntry.detailIdOrId(), song.mid());
                        adjustPlaylistCount(cacheEntry.id(), -1);
                    }
                }));
    }

    /** 让歌曲菜单锚定在点击位置（右侧）。 */
    private static void placeSongMenu() {
        UiElement popup = find("song-menu");
        if (popup == null || popup.parent() == null) {
            return;
        }
        UiElement parent = popup.parent();
        popup.measure(parent.width(), parent.height());
        float width = popup.measuredWidth() > 0f ? popup.measuredWidth() : 96f;
        float height = popup.measuredHeight() > 0f ? popup.measuredHeight() : 30f;
        float left;
        float top;
        if (songMenuAtCursor) {
            // 右键：菜单从点击位置向右下展开（左上角贴点击点）。
            left = songMenuX + 1f - parent.screenX();
            top = songMenuY + 1f - parent.screenY();
        } else {
            left = songMenuX + 10f - parent.screenX();
            top = songMenuY - height / 2f - parent.screenY();
        }
        // 有意不限制在窗口内：靠近窗口边缘时菜单可以延伸到窗口外。
        var params = popup.layoutParams();
        if (Math.abs(params.left - left) > 0.5f || Math.abs(params.top - top) > 0.5f) {
            params.left = left;
            params.top = top;
            popup.invalidateLayout();
        }
    }

    public static Signal<Float> customZoomScale() {
        return CUSTOM_ZOOM;
    }

    public static Signal<String> appTitle() {
        return APP_TITLE;
    }

    /** 主题外观页的「应用」按钮：保存主界面标题并立即刷新标题栏。 */
    public static void applyAppTitle() {
        String title = APP_TITLE.peek() == null ? "" : APP_TITLE.peek().trim();
        if (title.isEmpty()) {
            Toast.show("标题不能为空");
            return;
        }
        title = TextWidthLimit.limit(title, 12f);
        APP_TITLE.set(title);
        com.nana.musicplayer.config.MusicPlayerConfig.setAppTitle(title);
        setText("app-title", title);
        Toast.show("主界面标题已修改");
    }

    /** 重建播放器界面，使新的缩放或字体设置立即生效。 */
    private static void rebuildPlayerScreen() {
        if (!(Minecraft.getInstance().screen instanceof PlayerScreen)) {
            return;
        }
        // 重建会重置设置界面状态，因此先记住当前所在位置。
        boolean settingsOpen = SETTINGS_OPEN.peek();
        int tab = SETTINGS_TAB.peek();
        Minecraft.getInstance().setScreen(new PlayerScreen());
        if (settingsOpen) {
            SETTINGS_OPEN.set(true);
            selectSettingsTab(tab);
        }
    }

    /** 重建播放器界面，使新的缩放立即生效。 */
    private static void applyZoomSetting() {
        rebuildPlayerScreen();
    }

    /** “跟随游戏缩放”开关会立即生效。 */
    public static void onZoomChanged() {
        com.nana.musicplayer.config.MusicPlayerConfig.setFollowGameguiZoom(FOLLOW_GAME_ZOOM.peek());
        applyZoomSetting();
    }

    /** “应用”按钮提交自定义缩放（跟随游戏缩放时该设置不生效）。 */
    public static void applyCustomZoom() {
        if (Boolean.TRUE.equals(FOLLOW_GAME_ZOOM.peek())) {
            Toast.show("已跟随游戏缩放，自定义缩放不生效");
            return;
        }
        com.nana.musicplayer.config.MusicPlayerConfig.setFollowGameguiZoom(FOLLOW_GAME_ZOOM.peek());
        com.nana.musicplayer.config.MusicPlayerConfig.setCustomZoomScale(CUSTOM_ZOOM.peek());
        setText("customZoom-value", String.format("%.2fx", CUSTOM_ZOOM.peek()));
        applyZoomSetting();
    }

    // ================================================================ 字体切换

    /** 初始化字体设置信号；Caxton 未安装时隐藏相关设置。 */
    private static void bindFontSettings() {
        boolean available = FontService.available();
        CAXTON_AVAILABLE.set(available);
        if (!available) {
            UI_FONT_SELECTION.set(FontService.FOLLOW);
            LYRIC_FONT_SELECTION.set(FontService.FOLLOW);
            return;
        }
        String pendingUi = pendingFontSelection(FontService.Target.UI);
        String pendingLyric = pendingFontSelection(FontService.Target.LYRIC);
        UI_FONT_SELECTION.set(pendingUi != null ? pendingUi
                : FontService.loadMenuValue(
                        com.nana.musicplayer.config.MusicPlayerConfig.uiFontSelection()));
        LYRIC_FONT_SELECTION.set(pendingLyric != null ? pendingLyric
                : FontService.loadMenuValue(
                        com.nana.musicplayer.config.MusicPlayerConfig.lyricFontSelection()));
    }

    /** 当前仍在加载中的选择；重建界面时保留它，避免下拉框闪回旧字体。 */
    private static String pendingFontSelection(FontService.Target target) {
        if (activeFontJob != null
                && activeFontJob.target() == target
                && isCurrentFontRequest(activeFontJob)) {
            return activeFontJob.selection();
        }
        for (FontJob job : FONT_JOBS) {
            if (job.target() == target && isCurrentFontRequest(job)) {
                return job.selection();
            }
        }
        return null;
    }

    /** 创建或刷新界面字体与歌词字体的下拉框。 */
    private static void ensureFontControls() {
        if (!FontService.available()) {
            uiFontSelect = null;
            lyricFontSelect = null;
            return;
        }
        uiFontSelect = createFontSelect(FontService.Target.UI,
                UI_FONT_SELECTION, "ui-font-select-host");
        lyricFontSelect = createFontSelect(FontService.Target.LYRIC,
                LYRIC_FONT_SELECTION, "lyric-font-select-host");
    }

    /** 由 F9 调用：界面字体未就绪时先等待，首次创建界面就直接使用选定字体。 */
    public static void requestOpenPlayerScreen() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null) {
            return;
        }
        pendingPlayerScreenOpen = true;
        tickFonts();
        openPendingPlayerScreenIfReady();
    }

    private static void openPendingPlayerScreenIfReady() {
        if (!pendingPlayerScreenOpen) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null) {
            pendingPlayerScreenOpen = false;
            return;
        }
        if (minecraft.font == null || hasFontJob(FontService.Target.UI)) {
            return;
        }
        pendingPlayerScreenOpen = false;
        minecraft.setScreen(new PlayerScreen());
    }

    private static Select<String> createFontSelect(
            FontService.Target target, Signal<String> selection, String hostId) {
        List<String> values = FontService.listValues();
        String current = selection.peek();
        if (!values.contains(current)) {
            current = FontService.FOLLOW;
            selection.set(current);
            saveFontSelection(target, current);
        }
        Select<String> select = new Select<>(selection, values)
                .labels(FontService::label)
                .labelColors(FontService::labelColor)
                .maxRows(8)
                .clickSound(false)
                .dropdownBackground(0xFFFFFFFF)
                .dropdownMatchWidth(true)
                .dropdownShadow(Shadow.of(0f, 5f, 0x24000000))
                .onChange(value -> onFontSelected(target, value));
        select.styleClass("select settings-select settings-font-select");
        select.style(builder -> builder
                .set(Styles.BACKGROUND, Brush.solid(0))
                .set(Styles.RADIUS, Radii.all(5f))
                .set(Styles.FONT_SCALE, 0.9f));
        select.width(Dim.FILL);
        select.height(Dim.FILL);
        UiElement host = find(hostId);
        if (host != null) {
            host.clearChildren();
            host.addChild(select);
        }
        return select;
    }

    /** 用户在下拉框中选择字体后的处理：已加载则立即应用，否则异步加载；已缓存字体不弹遮罩。 */
    private static void onFontSelected(FontService.Target target, String value) {
        if (!FontService.available()) {
            revertFontSelection(target);
            return;
        }
        String normalized = FontService.loadMenuValue(value);
        if (!normalized.equals(value)) {
            setFontSelectionSignal(target, normalized);
            saveFontSelection(target, normalized);
            value = normalized;
        }
        // 当前已经有一个等待中的同样选择（尤其是已缓存字体的静默加载）时，
        // 重复点击不需要重新加载。
        if (hasCurrentFontJobFor(target, value)) {
            return;
        }
        // 新的选择会取代旧请求；旧的安静加载即使稍后完成也不能覆盖新选择。
        int requestId = nextFontRequest(target);
        removeQueuedFontJobs(target);
        if (FontService.isFollow(value)) {
            if (FontService.isFollow(FontService.currentKey(target))) {
                setFontSelectionSignal(target, FontService.FOLLOW);
                saveFontSelection(target, FontService.FOLLOW);
                return;
            }
            applyFollowFont(target);
            return;
        }
        String current = FontService.currentKey(target);
        if (value.equals(current)) {
            saveFontSelection(target, value);
            setFontSelectionSignal(target, value);
            return;
        }
        LoadedFont loaded = FontService.findLoaded(value);
        if (loaded != null) {
            try {
                applyLoadedFont(target, value, loaded);
            } catch (Throwable error) {
                handleApplyFailure(target, error);
            }
            return;
        }
        FONT_JOBS.addLast(new FontJob(target, value, requestId));
        pumpFontJobs();
    }

    private static void applyLoadedFont(FontService.Target target,
                                        String selection, LoadedFont loaded) {
        LoadedFont actual = FontService.attach(target, selection, loaded);
        if (target == FontService.Target.UI) {
            var font = actual.uiFont();
            LuminaFonts.set(font);
            saveFontSelection(target, selection);
            UI_FONT_SELECTION.set(selection);
            rebuildPlayerScreen();
        } else {
            LyricLineRenderer.setGlyphSource(actual.lyricGlyphSource());
            saveFontSelection(target, selection);
            LYRIC_FONT_SELECTION.set(selection);
        }
    }

    /** 将 UI 或歌词字体恢复为跟随游戏字体。 */
    private static void applyFollowFont(FontService.Target target) {
        if (target == FontService.Target.UI) {
            LuminaFonts.clear();
            FontService.clearTarget(target);
            saveFontSelection(target, FontService.FOLLOW);
            UI_FONT_SELECTION.set(FontService.FOLLOW);
            rebuildPlayerScreen();
        } else {
            LyricLineRenderer.resetGlyphSource();
            FontService.clearTarget(target);
            saveFontSelection(target, FontService.FOLLOW);
            LYRIC_FONT_SELECTION.set(FontService.FOLLOW);
        }
    }

    private static void revertFontSelection(FontService.Target target) {
        String current = FontService.currentKey(target);
        setFontSelectionSignal(target, current);
        saveFontSelection(target, current);
    }

    private static void handleLoadFailure(FontService.Target target, Throwable error) {
        NanaMusicPlayer.LOGGER.warn("[font] failed to load {} font: {}",
                target, error.toString());
        Toast.show("字体加载失败：" + fontErrorText(error));
        revertFontSelection(target);
    }

    private static void handleApplyFailure(FontService.Target target, Throwable error) {
        NanaMusicPlayer.LOGGER.warn("[font] failed to apply {} font: {}",
                target, error.toString());
        Toast.show("字体应用失败：" + fontErrorText(error));
        applyFollowFont(target);
    }

    private static String fontErrorText(Throwable error) {
        if (error == null) {
            return "未知错误";
        }
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        if (message == null || message.isBlank()) {
            message = root.getClass().getSimpleName();
        }
        message = message.replace('\n', ' ').replace('\r', ' ');
        return message.length() > 90 ? message.substring(0, 90) + "…" : message;
    }

    private static boolean hasFontJob(FontService.Target target) {
        if (activeFontJob != null && activeFontJob.target() == target) {
            return true;
        }
        for (FontJob job : FONT_JOBS) {
            if (job.target() == target) {
                return true;
            }
        }
        return false;
    }

    private static int nextFontRequest(FontService.Target target) {
        if (target == FontService.Target.UI) {
            return ++uiFontRequestId;
        }
        return ++lyricFontRequestId;
    }

    private static int currentFontRequestId(FontService.Target target) {
        return target == FontService.Target.UI ? uiFontRequestId : lyricFontRequestId;
    }

    private static boolean isCurrentFontRequest(FontJob job) {
        return job.requestId() == currentFontRequestId(job.target());
    }

    private static boolean hasCurrentFontJobFor(FontService.Target target, String selection) {
        if (activeFontJob != null
                && activeFontJob.target() == target
                && isCurrentFontRequest(activeFontJob)
                && activeFontJob.selection().equals(selection)) {
            return true;
        }
        for (FontJob job : FONT_JOBS) {
            if (job.target() == target
                    && isCurrentFontRequest(job)
                    && job.selection().equals(selection)) {
                return true;
            }
        }
        return false;
    }

    private static void removeQueuedFontJobs(FontService.Target target) {
        FONT_JOBS.removeIf(job -> job.target() == target);
    }

    private static void saveFontSelection(FontService.Target target, String value) {
        if (target == FontService.Target.UI) {
            com.nana.musicplayer.config.MusicPlayerConfig.setUiFontSelection(value);
        } else {
            com.nana.musicplayer.config.MusicPlayerConfig.setLyricFontSelection(value);
        }
    }

    private static void setFontSelectionSignal(FontService.Target target, String value) {
        if (target == FontService.Target.UI) {
            UI_FONT_SELECTION.set(value);
        } else {
            LYRIC_FONT_SELECTION.set(value);
        }
    }

    /** 每帧检查持久化配置是否尚未应用；不依赖播放器窗口是否打开。 */
    public static void tickFonts() {
        if (!FontService.available() || Minecraft.getInstance().font == null) {
            return;
        }
        // 资源重载会替换 Minecraft 全局字体；手动字体使用的回退 provider 也会失效，
        // 因此按配置重新生成。跟随游戏时 override 为空，本来就会自动使用新字体。
        Object currentMinecraftFont = Minecraft.getInstance().font;
        if (lastMinecraftFont == null) {
            lastMinecraftFont = currentMinecraftFont;
        } else if (lastMinecraftFont != currentMinecraftFont) {
            lastMinecraftFont = currentMinecraftFont;
            resetFontsForResourceReload();
        }
        // 已缓存但异常缓慢（例如缓存损坏被 Caxton 重新生成）时再补上遮罩。
        if (activeFontJob != null
                && activeFontQuiet
                && !Boolean.TRUE.equals(FONT_LOADING.peek())
                && isCurrentFontRequest(activeFontJob)
                && System.nanoTime() - activeFontQuietStartedAt
                        > QUIET_FONT_OVERLAY_DELAY_NANOS) {
            FONT_LOADING.set(true);
        }
        ensureConfiguredFontJob(FontService.Target.UI,
                com.nana.musicplayer.config.MusicPlayerConfig.uiFontSelection());
        ensureConfiguredFontJob(FontService.Target.LYRIC,
                com.nana.musicplayer.config.MusicPlayerConfig.lyricFontSelection());
        openPendingPlayerScreenIfReady();
    }

    /** 资源重载后丢弃旧字体，随后由 tickFonts 按配置重新加载。 */
    private static void resetFontsForResourceReload() {
        fontGeneration++;
        FONT_JOBS.clear();
        activeFontJob = null;
        activeFontQuiet = false;
        FONT_LOADING.set(false);
        LuminaFonts.clear();
        LyricLineRenderer.resetGlyphSource();
        FontService.resetAll();
        UI_FONT_SELECTION.set(FontService.loadMenuValue(
                com.nana.musicplayer.config.MusicPlayerConfig.uiFontSelection()));
        LYRIC_FONT_SELECTION.set(FontService.loadMenuValue(
                com.nana.musicplayer.config.MusicPlayerConfig.lyricFontSelection()));
        // 跟随游戏字体时，资源包可能改变了字形宽度，需要重建界面重新排版。
        if (FontService.isFollow(UI_FONT_SELECTION.peek())
                && Minecraft.getInstance().screen instanceof PlayerScreen) {
            Minecraft.getInstance().execute(PlayerWindow::rebuildPlayerScreen);
        }
    }

    private static void ensureConfiguredFontJob(FontService.Target target,
                                                String configured) {
        if (configured.equals(FontService.currentKey(target))) {
            return;
        }
        if (hasFontJob(target)) {
            return;
        }
        String desired = FontService.loadMenuValue(configured);
        if (!desired.equals(configured)) {
            saveFontSelection(target, desired);
            setFontSelectionSignal(target, desired);
        }
        if (desired.equals(FontService.currentKey(target))) {
            return;
        }
        FONT_JOBS.addLast(new FontJob(target, desired, nextFontRequest(target)));
        pumpFontJobs();
    }

    /** 顺序处理字体加载任务，保证同一时间只有一个大字体在后台生成。 */
    private static void pumpFontJobs() {
        if (activeFontJob != null) {
            return;
        }
        while (!FONT_JOBS.isEmpty()) {
            FontJob job = FONT_JOBS.pollFirst();
            if (!isCurrentFontRequest(job)) {
                continue;
            }
            if (FontService.isFollow(job.selection())) {
                applyFollowFont(job.target());
                continue;
            }
            LoadedFont loaded = FontService.findLoaded(job.selection());
            if (loaded != null) {
                try {
                    applyLoadedFont(job.target(), job.selection(), loaded);
                } catch (Throwable error) {
                    handleApplyFailure(job.target(), error);
                }
                continue;
            }
            activeFontJob = job;
            // 已缓存字体读取很快，界面保持可用且不弹出等待遮罩；首次生成仍显示遮罩。
            boolean quiet = FontService.isCached(job.selection());
            activeFontQuiet = quiet;
            activeFontQuietStartedAt = System.nanoTime();
            FONT_LOADING.set(!quiet);
            int generation = fontGeneration;
            FONT_LOADER.submit(() -> {
                LoadedFont result = null;
                Throwable failure = null;
                try {
                    result = FontService.load(job.selection());
                } catch (Throwable error) {
                    failure = error;
                }
                LoadedFont loadedResult = result;
                Throwable loadFailure = failure;
                Minecraft.getInstance().execute(() ->
                        completeFontJob(generation, job, loadedResult, loadFailure));
            });
            return;
        }
        FONT_LOADING.set(false);
    }

    private static void completeFontJob(int generation, FontJob job,
                                        LoadedFont loaded, Throwable failure) {
        if (generation != fontGeneration || activeFontJob != job) {
            if (loaded != null) {
                try {
                    loaded.close();
                } catch (Throwable ignored) {
                }
            }
            return;
        }
        // 用户在安静加载期间又改了字体选择：这次结果已经过期，不能覆盖新选择。
        if (!isCurrentFontRequest(job)) {
            if (loaded != null) {
                try {
                    loaded.close();
                } catch (Throwable ignored) {
                }
            }
            activeFontJob = null;
            activeFontQuiet = false;
            pumpFontJobs();
            openPendingPlayerScreenIfReady();
            return;
        }
        try {
            if (failure != null || loaded == null) {
                handleLoadFailure(job.target(),
                        failure == null ? new IllegalStateException("字体加载失败") : failure);
            } else {
                try {
                    applyLoadedFont(job.target(), job.selection(), loaded);
                } catch (Throwable error) {
                    handleApplyFailure(job.target(), error);
                }
            }
        } finally {
            activeFontJob = null;
            activeFontQuiet = false;
        }
        pumpFontJobs();
        openPendingPlayerScreenIfReady();
    }

    /** 离开世界时释放字体资源；配置保留，下次打开界面会重新加载。 */
    public static void resetFontsOnWorldExit() {
        fontGeneration++;
        FONT_JOBS.clear();
        activeFontJob = null;
        activeFontQuiet = false;
        pendingPlayerScreenOpen = false;
        FONT_LOADING.set(false);
        LuminaFonts.clear();
        LyricLineRenderer.resetGlyphSource();
        FontService.resetAll();
        UI_FONT_SELECTION.set(FontService.FOLLOW);
        LYRIC_FONT_SELECTION.set(FontService.FOLLOW);
        uiFontSelect = null;
        lyricFontSelect = null;
    }

    public static Signal<Boolean> toastVisible() {
        return Toast.visible();
    }

    public static Signal<Boolean> searchOpen() {
        return SearchPanel.searchMode();
    }

    public static Signal<String> searchQuery() {
        return SearchPanel.query();
    }



    public static Signal<Boolean> discoverTab() {
        return DISCOVER_TAB;
    }

    public static Signal<Boolean> playlistsTab() {
        return PLAYLISTS_TAB;
    }

    /** 在左栏的发现列表与歌单列表之间切换。 */
    public static void showDiscover() {
        MusicRoomPanel.forgetPage();
        showDiscoverQuiet();
    }

    /** 同上，但不清除记忆的房间页面（用于窗口重建）。 */
    static void showDiscoverQuiet() {
        if (Boolean.TRUE.equals(DISCOVER_TAB.peek())) {
            return;   // 已在该页签：不重复播放动画
        }
        startPageSlide("discover-list-host", -1f);
        DISCOVER_TAB.set(true);
        PLAYLISTS_TAB.set(false);
        rememberedListTab = "discover";
        pendingScrollRestore = true;
        updateListTabs();
        if (discoverList != null && DISCOVER_SONGS.isEmpty()
                && DISCOVER_NEXT.isEmpty() && !discoverLoading) {
            loadDiscover();
        }
    }

    public static void showPlaylists() {
        MusicRoomPanel.forgetPage();
        showPlaylistsQuiet();
    }

    /** 同上，但不清除记忆的房间页面（用于窗口重建）。 */
    static void showPlaylistsQuiet() {
        if (Boolean.TRUE.equals(PLAYLISTS_TAB.peek())) {
            return;   // 已在该页签
        }
        startPageSlide("playlist-list-host", 1f);
        DISCOVER_TAB.set(false);
        PLAYLISTS_TAB.set(true);
        rememberedListTab = "playlists";
        pendingScrollRestore = true;
        updateListTabs();
    }

    /**
     * 给列表页签上色。取值来自外部的 player_main.css，便于在 CSS 中调整：
     * 存在激活规则（.playlists-tab-label.active）时优先使用，否则使用 --nana-* 变量。
     */
    private static void updateListTabs() {
        boolean discover = DISCOVER_TAB.peek();
        int textColor = cssColor("--nana-text", 0xFF1A1A1A);
        int mutedColor = cssColor("--nana-muted", 0xFF8A8F98);
        float activeScale = cssFloat("--nana-tab-active-scale", 1.05f);

        String activeFont = cssRuleValue("\\.playlists-tab-label\\.active", "font-size");
        if (activeFont != null) {
            try {
                activeScale = Float.parseFloat(activeFont.replace("x", "").trim());
            } catch (Exception ignored) {
                // 保留变量/默认值
            }
        }
        String activeColor = cssRuleValue("\\.playlists-tab-label\\.active", "color");
        int activeTextColor = textColor;
        if (activeColor != null) {
            activeTextColor = resolveCssColor(activeColor, textColor);
        }

        tabStyle("tab-discover-label", discover, activeTextColor, mutedColor, activeScale);
        tabStyle("tab-playlists-label", !discover, activeTextColor, mutedColor, activeScale);
    }

    private static void tabStyle(String id, boolean active, int activeColor, int mutedColor,
                                 float activeScale) {
        UiElement label = find(id);
        if (label == null) {
            return;
        }
        label.setStyle(label.inlineStyle().toBuilder()
                .set(Styles.TEXT_COLOR, active ? activeColor : mutedColor)
                .set(Styles.FONT_SCALE, active ? activeScale : 1f)
                .build());
    }

    /** 解析 "var(--x)" 或字面量颜色；无法解析时使用回退值。 */
    private static int resolveCssColor(String value, int fallback) {
        String trimmed = value.trim();
        if (trimmed.startsWith("var(")) {
            int open = trimmed.indexOf("--");
            int close = trimmed.indexOf(')');
            if (open >= 0 && close > open) {
                return cssColor(trimmed.substring(open, close).trim(), fallback);
            }
            return fallback;
        }
        try {
            if (trimmed.startsWith("#")) {
                String hex = trimmed.substring(1);
                if (hex.length() == 6) {
                    return 0xFF000000 | Integer.parseInt(hex, 16);
                }
                if (hex.length() == 8) {
                    return (int) Long.parseLong(hex, 16);
                }
            }
        } catch (Exception ignored) {
            // 继续落到回退值
        }
        return fallback;
    }

    /** 返回给定 CSS 规则中 {@code property} 的最后一个值（没有则为 null）。 */
    private static String cssRuleValue(String selectorPattern, String property) {
        try {
            String css = UiFiles.read("ui/player_main.css");
            java.util.regex.Matcher rule = java.util.regex.Pattern
                    .compile(selectorPattern + "\\s*\\{([^}]*)\\}").matcher(css);
            String value = null;
            while (rule.find()) {
                java.util.regex.Matcher props = java.util.regex.Pattern
                        .compile(property + "\\s*:\\s*([^;]+);").matcher(rule.group(1));
                if (props.find()) {
                    value = props.group(1).trim();
                }
            }
            return value;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 从外部 CSS 文件读取颜色变量（例如 "--nana-text"）。 */
    static int cssColor(String name, int fallback) {
        String value = cssVar(name);
        if (value == null) {
            return fallback;
        }
        value = value.trim();
        try {
            if (value.startsWith("#")) {
                String hex = value.substring(1);
                if (hex.length() == 6) {
                    return 0xFF000000 | Integer.parseInt(hex, 16);
                }
                if (hex.length() == 8) {
                    return (int) Long.parseLong(hex, 16);
                }
            } else if (value.startsWith("rgb")) {
                int open = value.indexOf('(');
                int close = value.indexOf(')');
                String[] parts = value.substring(open + 1, close).split(",");
                if (parts.length >= 3) {
                    int r = Integer.parseInt(parts[0].trim());
                    int g = Integer.parseInt(parts[1].trim());
                    int b = Integer.parseInt(parts[2].trim());
                    int a = parts.length >= 4
                            ? Math.round(Float.parseFloat(parts[3].trim()) * 255f) : 255;
                    return (a << 24) | (r << 16) | (g << 8) | b;
                }
            }
        } catch (Exception ignored) {
            // 值格式错误：使用回退值
        }
        return fallback;
    }

    private static float cssFloat(String name, float fallback) {
        String value = cssVar(name);
        if (value == null) {
            return fallback;
        }
        try {
            return Float.parseFloat(value.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    /** 在外部样式表中查找 CSS 自定义属性。 */
    private static String cssVar(String name) {
        try {
            String css = UiFiles.read("ui/player_main.css");
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile(java.util.regex.Pattern.quote(name) + "\s*:\s*([^;]+);")
                    .matcher(css);
            if (m.find()) {
                return m.group(1);
            }
        } catch (Exception ignored) {
            // 没有外部 CSS：使用回退值
        }
        return null;
    }

    public static Signal<Boolean> settingsOpen() {
        return SETTINGS_OPEN;
    }

    public static Signal<Boolean> aboutOpen() {
        return ABOUT_OPEN;
    }

    public static Signal<Boolean> settingsCache() {
        return SETTINGS_CACHE;
    }

    public static Signal<Boolean> accentPickerOpen() {
        return ACCENT_PICKER_OPEN;
    }

    public static Signal<Integer> accentPickerColor() {
        return ACCENT_PICKER_COLOR;
    }

    public static Signal<Boolean> settingsLyric() {
        return SETTINGS_LYRIC;
    }

    public static Signal<Boolean> settingsKeys() {
        return SETTINGS_KEYS;
    }

    public static Signal<Boolean> settingsLog() {
        return SETTINGS_LOG;
    }

    public static Signal<Boolean> debugLog() {
        return DEBUG_LOG;
    }

    public static Signal<Boolean> settingsPlaceholder() {
        return SETTINGS_PLACEHOLDER;
    }

    public static Signal<Boolean> lyricFollowCover() {
        return LYRIC_FOLLOW_COVER;
    }

    public static Signal<Boolean> lyricGradient() {
        return LYRIC_GRADIENT;
    }

    public static Signal<Float> lyricGradientWidth() {
        return LYRIC_GRADIENT_WIDTH;
    }

    public static Signal<Float> lyricGradientWidth2() {
        return LYRIC_GRADIENT_WIDTH_2;
    }

    public static Signal<String> lyricPreset() {
        return LYRIC_PRESET;
    }

    public static Signal<String> lyricAlignment() {
        return LYRIC_ALIGNMENT;
    }

    public static Signal<String> lyricColorHex() {
        return LYRIC_COLOR_HEX;
    }

    public static Signal<Float> lyricFontScale() {
        return LYRIC_FONT_SCALE;
    }

    public static Signal<Float> lyricTranslationScale() {
        return LYRIC_TRANSLATION_SCALE;
    }

    public static Signal<Float> lyricTranslationAlpha() {
        return LYRIC_TRANSLATION_ALPHA;
    }

    public static Signal<Float> lyricGlowRadius() {
        return LYRIC_GLOW_RADIUS;
    }

    public static Signal<Float> lyricGlowStrength() {
        return LYRIC_GLOW_STRENGTH;
    }

    public static Signal<Float> lyricOutlineWidth() {
        return LYRIC_OUTLINE_WIDTH;
    }

    public static Signal<Float> lyricOutlineOpacity() {
        return LYRIC_OUTLINE_OPACITY;
    }

    public static Signal<Float> lyricInnerGlowWidth() {
        return LYRIC_INNER_GLOW_WIDTH;
    }

    public static Signal<Float> lyricInnerGlowOpacity() {
        return LYRIC_INNER_GLOW_OPACITY;
    }

    public static Signal<Float> lyricUnsungAlpha() {
        return LYRIC_UNSUNG_ALPHA;
    }

    public static Signal<Float> lyricContextAlpha() {
        return LYRIC_CONTEXT_ALPHA;
    }

    public static Signal<Float> lyricLines() {
        return LYRIC_LINES;
    }

    public static Signal<Float> lyricLineGap() {
        return LYRIC_LINE_GAP;
    }

    public static Signal<Float> lyricMaxChars() {
        return LYRIC_MAX_CHARS;
    }

    public static Signal<String> cacheLimit() {
        return CacheSettings.limit();
    }

    public static Signal<Boolean> cacheClearSongs() {
        return CacheSettings.clearSongs();
    }

    public static Signal<Boolean> cacheClearCovers() {
        return CacheSettings.clearCovers();
    }

    public static Signal<Boolean> cacheClearLyrics() {
        return CacheSettings.clearLyrics();
    }

    /** 设置/窗口层可挂载到的根 UI（供图片选择器使用）。 */
    public static io.github.ssbaxys.lumina.node.UiRoot uiRoot() {
        return root == null ? null : root.root();
    }

    public static Signal<Boolean> settingsAppearance() {
        return SETTINGS_APPEARANCE;
    }

    public static Signal<Boolean> settingsPlaylist() {
        return SETTINGS_PLAYLIST;
    }

    /** 是否显示字体切换设置（仅在安装 Caxton 时显示）。 */
    public static Signal<Boolean> caxtonAvailable() {
        return CAXTON_AVAILABLE;
    }

    /** 字体加载遮罩状态。 */
    public static Signal<Boolean> fontLoading() {
        return FONT_LOADING;
    }

    public static Signal<Float> backgroundBlur() {
        return BACKGROUND_BLUR;
    }

    public static Signal<Boolean> weatherEffectsEnabled() {
        return WEATHER_EFFECTS_ENABLED;
    }

    /** 离开世界或窗口真正关闭时清理天气引擎；缩放重建界面不会调用。 */
    public static void shutdownWeather() {
        WeatherManager.shutdown();
    }

    /** 开始捕获按键，以修改打开播放器的快捷键。 */
    public static void startKeyCapture() {
        com.nana.musicplayer.client.KeyBindings.startCaptureLumina();
        capturingKey = true;
        refreshKeyChip();
        setText("settings-key-chip", "…");
        setText("settings-key-hint", "请按下按键…（Esc 取消）");
    }

    /** 开始捕获「修饰键 + 按键」，以修改上一曲快捷键。 */
    public static void startPreviousSongKeyCapture() {
        com.nana.musicplayer.client.KeyBindings.startCapturePreviousSong();
        capturingKey = true;
        refreshKeyChip();
        setText("settings-prev-key-chip", "…");
        setText("settings-key-hint", "按下修饰键 + 按键…（Esc 取消）");
    }

    /** 开始捕获「修饰键 + 按键」，以修改下一曲快捷键。 */
    public static void startNextSongKeyCapture() {
        com.nana.musicplayer.client.KeyBindings.startCaptureNextSong();
        capturingKey = true;
        refreshKeyChip();
        setText("settings-next-key-chip", "…");
        setText("settings-key-hint", "按下修饰键 + 按键…（Esc 取消）");
    }

    /** 捕获到的上一曲 / 下一曲按键没有修饰键时更新提示，不结束捕获。 */
    public static void onComboCaptureRejected() {
        setText("settings-key-hint", "请使用 Ctrl / Alt / Win + 按键");
    }

    /** 关闭设置页或切换设置页签时取消未完成的按键捕获，避免快捷键一直等待。 */
    public static void cancelKeyCapture() {
        if (!capturingKey && !com.nana.musicplayer.client.KeyBindings.capturing) {
            return;
        }
        com.nana.musicplayer.client.KeyBindings.cancelCapture();
        capturingKey = false;
        refreshKeyChip();
        setText("settings-key-hint", "点击右侧按键后按下新的按键或组合键即可修改");
    }

    /** 按键捕获处理器在按键绑定完成（或取消）后调用。 */
    public static void onKeyCaptured() {
        if (!capturingKey) {
            return;
        }
        capturingKey = false;
        refreshKeyChip();
        setText("settings-key-hint", "点击右侧按键后按下新的按键或组合键即可修改");
    }

    private static void refreshKeyChip() {
        setText("settings-key-chip", com.nana.musicplayer.client.KeyBindings.openLuminaKeyText());
        setText("settings-prev-key-chip",
                com.nana.musicplayer.client.KeyBindings.prevSongComboText());
        setText("settings-next-key-chip",
                com.nana.musicplayer.client.KeyBindings.nextSongComboText());
    }



    public static void selectSettingsTab(int index) {
        cancelKeyCapture();
        int i = Math.max(0, Math.min(SETTINGS_TABS.length - 1, index));
        SETTINGS_TAB.set(i);
        SETTINGS_CACHE.set(i == 3);
        SETTINGS_KEYS.set(i == 4);
        SETTINGS_LOG.set(i == 5);
        SETTINGS_LYRIC.set(i == 1);
        SETTINGS_APPEARANCE.set(i == 2);
        SETTINGS_PLAYLIST.set(i == 0);
        SETTINGS_PLACEHOLDER.set(i != 0 && i != 1 && i != 2 && i != 3 && i != 4 && i != 5);
        setText("settings-placeholder", SETTINGS_TABS[i] + "（待开发功能）");
        updateSettingsIndicator();
        if (i == 0) {
            } else if (i == 1) {
            refreshLyricSettings();
        } else if (i == 2) {
            ensureFontControls();
            BackgroundManager.refreshBackgroundSettings();
        } else if (i == 3) {
            CacheSettings.refresh();
        } else if (i == 4) {
            refreshKeyChip();
        } else if (i == 5) {
            refreshPlayLog();
        }
    }

    /** 当前主题强调色（不透明 ARGB）。 */
    static int accentColor() {
        return 0xFF000000 | com.nana.musicplayer.config.MusicPlayerConfig.uiAccentColor();
    }

    /** 点击预设色块后立即切换全局强调色并持久化。 */
    public static void selectAccentPreset(String preset) {
        String id = preset == null ? "gray" : preset.trim().toLowerCase(java.util.Locale.ROOT);
        int color = 0;
        for (int i = 0; i < ACCENT_PRESET_IDS.length; i++) {
            if (ACCENT_PRESET_IDS[i].equals(id)) {
                color = ACCENT_PRESET_COLORS[i];
                break;
            }
        }
        if (color == 0) {
            return;
        }
        applyAccentSelection(color, id,
                com.nana.musicplayer.config.MusicPlayerConfig.uiAccentCustomColor());
    }

    private static void applyAccentSelection(int color, String preset, int customColor) {
        com.nana.musicplayer.config.MusicPlayerConfig.setUiAccentSelection(
                color & 0xFFFFFF, preset, customColor & 0xFFFFFF);
        ACCENT_PICKER_OPEN.set(false);
        closingAccentPicker = false;
        rebuildPlayerScreen();
    }

    /** 打开自定义强调色调色板，初始值取上次自定义颜色。 */
    public static void openAccentPicker() {
        if (ACCENT_PICKER_OPEN.peek() || closingAccentPicker) {
            return;
        }
        ACCENT_PICKER_COLOR.set(0xFF000000
                | com.nana.musicplayer.config.MusicPlayerConfig.uiAccentCustomColor());
        ACCENT_PICKER_OPEN.set(true);
        closingAccentPicker = false;
        placeAccentPicker();
        UiElement card = find("accent-picker-card");
        if (card != null) {
            card.stopAnimations();
            card.animate(Styles.OPACITY).from(0f).to(1f)
                    .duration(0.16f).ease(Easing.OUT_CUBIC).play();
            card.animate(Styles.SCALE).from(0.94f).to(1f)
                    .duration(0.16f).ease(Easing.OUT_BACK).play();
        }
    }

    public static void closeAccentPicker() {
        closeAccentPicker(null);
    }

    /** 弹窗关闭动画结束后再执行 {@code afterClose}，用于确认颜色后延迟重建界面。 */
    private static void closeAccentPicker(Runnable afterClose) {
        if (!ACCENT_PICKER_OPEN.peek() || closingAccentPicker) {
            return;
        }
        closingAccentPicker = true;
        UiElement card = find("accent-picker-card");
        if (card == null) {
            ACCENT_PICKER_OPEN.set(false);
            closingAccentPicker = false;
            if (afterClose != null) {
                afterClose.run();
            }
            return;
        }
        card.stopAnimations();
        card.animate(Styles.SCALE).from(1f).to(0.94f)
                .duration(0.12f).ease(Easing.IN_CUBIC).play();
        card.animate(Styles.OPACITY).from(1f).to(0f)
                .duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    ACCENT_PICKER_OPEN.set(false);
                    closingAccentPicker = false;
                    card.stopAnimations();
                    card.clearAnimatedStyle(Styles.OPACITY);
                    card.clearAnimatedStyle(Styles.SCALE);
                    if (afterClose != null) {
                        afterClose.run();
                    }
                }).play();
    }

    /** 确认自定义颜色：同时更新主强调色、所选 preset 和 add 图标背景色。 */
    public static void confirmAccentPicker() {
        if (!ACCENT_PICKER_OPEN.peek() || closingAccentPicker) {
            return;
        }
        int color = ACCENT_PICKER_COLOR.peek() == null
                ? 0xFFFFFFFF : ACCENT_PICKER_COLOR.peek() | 0xFF000000;
        final int chosen = color;
        closeAccentPicker(() -> applyAccentSelection(chosen, ACCENT_PRESET_CUSTOM, chosen));
    }

    /** 按当前配置刷新设置页中的色块、选中圈和自定义 add 图标背景。 */
    private static void syncAccentSwatches() {
        String selected = com.nana.musicplayer.config.MusicPlayerConfig.uiAccentPreset();
        boolean valid = ACCENT_PRESET_CUSTOM.equals(selected);
        for (String id : ACCENT_PRESET_IDS) {
            if (id.equals(selected)) {
                valid = true;
                break;
            }
        }
        if (!valid) {
            int accent = com.nana.musicplayer.config.MusicPlayerConfig.uiAccentColor();
            selected = ACCENT_PRESET_CUSTOM;
            for (int i = 0; i < ACCENT_PRESET_COLORS.length; i++) {
                if ((ACCENT_PRESET_COLORS[i] & 0xFFFFFF) == accent) {
                    selected = ACCENT_PRESET_IDS[i];
                    break;
                }
            }
        }
        for (int i = 0; i < ACCENT_PRESET_IDS.length; i++) {
            UiElement swatch = find("accent-swatch-" + ACCENT_PRESET_IDS[i]);
            if (swatch == null) {
                continue;
            }
            boolean chosen = ACCENT_PRESET_IDS[i].equals(selected);
            swatch.setStyleClass("accent-swatch" + (chosen ? " selected" : ""));
            swatch.setStyle(swatch.inlineStyle().toBuilder()
                    .set(Styles.BACKGROUND, Brush.solid(ACCENT_PRESET_COLORS[i]))
                    .build());
            UiElement check = find("accent-yes-" + ACCENT_PRESET_IDS[i]);
            if (check != null) {
                check.setVisible(chosen);
            }
        }
        UiElement custom = find("accent-swatch-custom");
        if (custom != null) {
            boolean chosen = ACCENT_PRESET_CUSTOM.equals(selected);
            custom.setStyleClass("accent-swatch" + (chosen ? " selected" : ""));
            custom.setStyle(custom.inlineStyle().toBuilder()
                    .set(Styles.BACKGROUND, Brush.solid(0xFF000000
                            | com.nana.musicplayer.config.MusicPlayerConfig.uiAccentCustomColor()))
                    .build());
        }
    }

    private static void placeAccentPicker() {
        UiElement card = find("accent-picker-card");
        if (card == null || card.parent() == null) {
            return;
        }
        UiElement parent = card.parent();
        if (parent.width() <= 0f || parent.height() <= 0f) {
            return;
        }
        card.measure(parent.width(), parent.height());
        float width = card.measuredWidth();
        float height = card.measuredHeight();
        if (width <= 0f || height <= 0f) {
            return;
        }
        var params = card.layoutParams();
        float left = (parent.width() - width) / 2f;
        float top = (parent.height() - height) / 2f;
        if (Math.abs(params.left - left) < 0.5f && Math.abs(params.top - top) < 0.5f) {
            return;
        }
        params.absolute = true;
        params.right = Float.NaN;
        params.bottom = Float.NaN;
        params.left = left;
        params.top = top;
        card.invalidateLayout();
    }

    private static void ensureSettingsIndicator() {
        UiElement host = find("settings-indicator-host");
        if (host == null || settingsIndicator != null) {
            return;
        }
        settingsIndicator = new SettingsTabIndicator();
        settingsIndicator.absolute(0f, 0f);
        settingsIndicator.width(Dim.px(Math.max(1f, host.width())));
        settingsIndicator.height(Dim.px(Math.max(1f, host.height())));
        // host 是第一层堆叠，因此指示条绘制在页签文字下方。
        host.addChild(settingsIndicator);
        updateSettingsIndicator();
    }

    private static void updateSettingsIndicator() {
        if (settingsIndicator == null) {
            return;
        }
        // 跟随页签元素的实际盒子：CSS 中的高度/间距可能单独变化。
        UiElement tabs = find("settings-tabs");
        UiElement tab = find("settings-tab-" + SETTINGS_TAB.peek());
        if (tabs != null && tab != null && tab.height() > 0f) {
            settingsIndicator.setBar(tab.screenX() - tabs.screenX(), tab.width(), tab.height());
            settingsIndicator.setTarget(tab.screenY() - tabs.screenY());
        } else {
            settingsIndicator.setTarget(
                    SETTINGS_TAB.peek() * SETTINGS_TAB_HEIGHT);
        }
        // 让覆盖层与页签列表同尺寸（首次布局时还没有尺寸）。
        UiElement host = find("settings-indicator-host");
        if (host != null && host.width() > 0f
                && Math.abs(settingsIndicator.width() - host.width()) > 0.5f) {
            settingsIndicator.width(Dim.px(host.width()));
            settingsIndicator.height(Dim.px(Math.max(1f, host.height())));
            settingsIndicator.invalidateLayout();
        }
    }

    public static void toggleMenu() {
        if (MESSAGE_OPEN.peek()) {
            closeMessages();
            return;
        }
        if (MENU_OPEN.peek() && !closingMenu) {
            closeMenu();
            return;
        }
        closingMenu = false;
        MENU_OPEN.set(true);
        UiElement card = find("hamburger-menu");
        if (card != null) {
            card.stopAnimations();
            card.animate(Styles.OPACITY).from(0f).to(1f).duration(0.16f).ease(Easing.OUT_CUBIC).play();
            card.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.16f).ease(Easing.OUT_BACK).play();
        }
    }

    public static void closeMenu() {
        if (!MENU_OPEN.peek() || closingMenu) {
            return;
        }
        closingMenu = true;
        UiElement card = find("hamburger-menu");
        if (card == null) {
            closingMenu = false;
            MENU_OPEN.set(false);
            return;
        }
        card.stopAnimations();
        card.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        card.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    MENU_OPEN.set(false);
                    closingMenu = false;
                    card.stopAnimations();
                    card.clearAnimatedStyle(Styles.OPACITY);
                    card.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    public static Signal<Boolean> logoutConfirmOpen() {
        return LOGOUT_OPEN;
    }

    public static void requestLogout() {
        // `enabled` 只会让该行变灰；点击监听仍会触发，因此在这里判断登录状态。
        if (!loggedIn()) {
            return;
        }
        closeMenu();
        LOGOUT_OPEN.set(true);
        animateLogoutDialog(true);
    }

    public static void cancelLogout() {
        if (!LOGOUT_OPEN.peek() || closingLogout) {
            return;
        }
        closingLogout = true;
        UiElement dialog = find("logout-confirm");
        if (dialog == null) {
            closingLogout = false;
            LOGOUT_OPEN.set(false);
            return;
        }
        dialog.stopAnimations();
        dialog.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        dialog.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    LOGOUT_OPEN.set(false);
                    closingLogout = false;
                    dialog.stopAnimations();
                    dialog.clearAnimatedStyle(Styles.OPACITY);
                    dialog.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    public static void confirmLogout() {
        if (!LOGOUT_OPEN.peek() || closingLogout) {
            return;
        }
        closingLogout = true;
        UiElement dialog = find("logout-confirm");
        if (dialog == null) {
            LOGOUT_OPEN.set(false);
            closingLogout = false;
            logoutAndRefresh();
            return;
        }
        dialog.stopAnimations();
        dialog.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        dialog.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    LOGOUT_OPEN.set(false);
                    closingLogout = false;
                    dialog.stopAnimations();
                    dialog.clearAnimatedStyle(Styles.OPACITY);
                    dialog.clearAnimatedStyle(Styles.SCALE);
                    logoutAndRefresh();
                }).play();
    }

    /** 让音量面板锚定在音量图标正上方。 */
    private static void placeVolumePopup() {
        UiElement popup = find("volume-popup");
        UiElement button = find("btn-volume");
        if (popup == null || button == null || popup.parent() == null || button.width() <= 0f) {
            return;
        }
        UiElement parent = popup.parent();
        // 第一帧回退到 CSS 尺寸：窗口刚打开时面板尚未完成布局，
        // 若等下一帧再定位会让它跳一下。
        float popupWidth = popup.width() > 0f ? popup.width() : 20f;
        float popupHeight = popup.height() > 0f ? popup.height() : 64f;
        float left = button.screenX() + button.width() / 2f - popupWidth / 2f - parent.screenX();
        float top = button.screenY() - popupHeight - 4f - parent.screenY();
        var params = popup.layoutParams();
        if (Math.abs(params.left - left) < 0.5f && Math.abs(params.top - top) < 0.5f) {
            return;
        }
        params.absolute = true;
        // CSS 规则设置了 right/bottom，布局中它们优先于 left/top，因此先清除。
        params.right = Float.NaN;
        params.bottom = Float.NaN;
        params.left = left;
        params.top = top;
        popup.invalidateLayout();
    }

    /** 让对话框在父容器内居中（不支持 CSS 百分比坐标）。 */
    private static void centerLogoutDialog() {
        UiElement dialog = find("logout-confirm");
        if (dialog == null) {
            return;
        }
        UiElement parent = dialog.parent();
        if (parent == null || parent.width() <= 0f || dialog.width() <= 0f) {
            return;
        }
        var params = dialog.layoutParams();
        float left = (parent.width() - dialog.width()) / 2f;
        float top = (parent.height() - dialog.height()) / 2f;
        if (Math.abs(params.left - left) < 0.5f && Math.abs(params.top - top) < 0.5f) {
            return;
        }
        params.left = left;
        params.top = top;
        dialog.invalidateLayout();
    }

    private static void animateLogoutDialog(boolean open) {
        UiElement dialog = find("logout-confirm");
        if (dialog == null) {
            return;
        }
        dialog.stopAnimations();
        if (open) {
            dialog.animate(Styles.OPACITY).from(0f).to(1f).duration(0.16f).ease(Easing.OUT_CUBIC).play();
            dialog.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.16f).ease(Easing.OUT_BACK).play();
        }
    }

    /** 当前界面是否有任何弹窗处于打开状态。 */
    public static boolean hasPopupOpen() {
        return LOGOUT_OPEN.peek() || SETTINGS_OPEN.peek() || ABOUT_OPEN.peek()
                || MENU_OPEN.peek() || PROFILE_OPEN.peek() || VOLUME_OPEN.peek()
                || QUEUE_OPEN.peek() || MESSAGE_OPEN.peek() || SHARE_CARD_OPEN.peek()
                || ACCENT_PICKER_OPEN.peek();
    }

    /** 右键菜单的触发条件：主界面之外的各种弹窗 / 浮层都没有打开。 */
    static boolean hasBlockingOverlay() {
        return hasPopupOpen()
                || SONG_MENU_OPEN.peek()
                || ADD_TO_PLAYLIST_OPEN.peek()
                || MusicRoomPanel.hasCardOpen();
    }

    /**
     * Esc 处理：先关闭最上层的弹窗。确实关闭了某物时返回 true，使界面保持打开。
     */
    public static boolean closeTopmostPopup() {
        // 房间卡片位于窗口内容之上，因此优先关闭。
        if (MusicRoomPanel.closeTopmostCard()) {
            return true;
        }
        if (SHARE_CARD_OPEN.peek()) {
            closeShareCard();
            return true;
        }
        if (ABOUT_OPEN.peek()) {
            closeAbout();
            return true;
        }
        if (ACCENT_PICKER_OPEN.peek()) {
            closeAccentPicker();
            return true;
        }
        if (SETTINGS_OPEN.peek()) {
            closeSettings();
            return true;
        }
        if (LOGOUT_OPEN.peek()) {
            cancelLogout();
            return true;
        }
        if (MENU_OPEN.peek()) {
            closeMenu();
            return true;
        }
        if (PROFILE_OPEN.peek()) {
            closeProfile();
            return true;
        }
        if (VOLUME_OPEN.peek()) {
            closeVolumePopup();
            return true;
        }
        if (MESSAGE_OPEN.peek()) {
            closeMessages();
            return true;
        }
        if (QUEUE_OPEN.peek()) {
            closeQueue();
            return true;
        }
        return false;
    }

    /** 凭据失效时由网络层调用。 */
    public static void logoutBecauseExpired() {
        logoutAndRefresh();
        Toast.show("登录凭证已过期，请重新登录");
    }

    /** 通过公共逻辑退出登录，然后重新加载 Lumina 列表。 */
    public static void logoutAndRefresh() {
        loginEpoch++;
        loginChecking = false;
        lastLoginCheckAt = 0L;
        com.nana.musicplayer.music.LoginStore.clear();
        var library = MusicLibrary.get();
        if (library.source() instanceof com.nana.musicplayer.music.HttpMusicSource http) {
            http.clearApiCookie();
        }
        com.nana.musicplayer.config.MusicPlayerConfig.setQqUin("");
        COOKIE_TEXT.set("");
        library.setLoggedIn(false);
        library.clearCaches();
        LOGGED_IN.set(false);
        MusicRoomPanel.reportStatus();
        closeMenu();
        appliedAvatarUin = null;
        playlistsLoaded = false;
        PLAYLISTS.clear();
        selectedIndex = 0;
        updateProfile();
        loadPlaylists();
    }

    public static Signal<Boolean> profileOpen() {
        return PROFILE_OPEN;
    }

    public static void openProfile() {
        closingProfile = false;
        PROFILE_OPEN.set(true);
        clearAvatarHover();
        updateProfile();
        // 强制重新应用，使卡片即使在第一帧错过时机也能显示头像。
        appliedAvatarUin = null;
        UiElement card = find("profile-card");
        if (card != null) {
            card.stopAnimations();
            card.animate(Styles.OPACITY).from(0f).to(1f).duration(0.16f).ease(Easing.OUT_CUBIC).play();
            card.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.16f).ease(Easing.OUT_BACK).play();
        }
    }

    public static void closeProfile() {
        if (!PROFILE_OPEN.peek() || closingProfile) {
            return;
        }
        closingProfile = true;
        clearAvatarHover();
        // 重置登录面板，使卡片重新打开时处于初始状态。
        QR_OPEN.set(false);
        COOKIE_OPEN.set(false);
        COOKIE_TEXT.set("");
        UiElement card = find("profile-card");
        if (card == null) {
            closingProfile = false;
            PROFILE_OPEN.set(false);
            return;
        }
        card.stopAnimations();
        card.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        card.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    PROFILE_OPEN.set(false);
                    closingProfile = false;
                    card.stopAnimations();
                    card.clearAnimatedStyle(Styles.OPACITY);
                    card.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    /**
     * 背景层会拦截指针事件，头像收不到 MOUSE_LEAVE，悬停缩放会一直保留；
     * 因此打开/关闭卡片时显式清除悬停状态。
     */
    private static void clearAvatarHover() {
        if (find("avatar-button") != null) {
            find("avatar-button").setState(State.HOVERED, false);
        }
    }

    private static void updateProfile() {
        String uin = com.nana.musicplayer.config.MusicPlayerConfig.qqUin();
        if (uin == null) {
            uin = "";
        }
        if (uin.isBlank()) {
            // 未登录：不请求昵称，只设置默认标签。
            setText("profile-qq", "QQ: 未登录");
            setText("profile-nick", "未登录");
            VIP.set(false);
            return;
        }
        setText("profile-qq", "QQ: " + uin);
        setText("profile-nick", "加载中...");
        MusicLibrary.get().fetchNickname().thenAccept(nick -> Minecraft.getInstance().execute(() ->
                setText("profile-nick", nick == null || nick.isBlank() ? "未登录" : nick)));
        applyVip(MusicLibrary.get().cachedVipKind());
        if (!MusicLibrary.get().vipFresh(VIP_TTL_MS)) {
            MusicLibrary.get().checkVipKind().thenAccept(kind ->
                    Minecraft.getInstance().execute(() -> applyVip(kind)));
        }
    }

    /**
     * 标题栏和个人资料卡片共用一个头像资源。它在每帧 tick 中执行，因此可以等待布局完成：
     * 图标尺寸取自元素的实际尺寸（由 CSS 设置），不在此处写死。
     */
    private static void ensureAvatar() {
        String uin = com.nana.musicplayer.config.MusicPlayerConfig.qqUin();
        if (uin == null) {
            uin = "";
        }
        // 只有已登录账号才有头像可加载；未登录始终使用默认图标。
        if (uin.isBlank()) {
            if (!"".equals(appliedAvatarUin)) {
                UiElement box = find("avatar-button");
                if (box == null || box.width() <= 0f) {
                    return;
                }
                appliedAvatarUin = "";
                applyAvatarTexture(IconTextures.ref(DEFAULT_AVATAR));
            }
            return;
        }
        if (uin.equals(appliedAvatarUin)) {
            return;
        }
        UiElement avatar = find("avatar-button");
        if (avatar == null || avatar.width() <= 0f) {
            return; // 布局尚未执行
        }
        appliedAvatarUin = uin;
        // 头像同样请求上游可提供的最大分辨率，并保留未裁切原图；
        // 圆形由 RoundedTextureIcon 在最终显示分辨率上做 SDF 遮罩，避免低分辨率预烘焙发虚。
        String url = "https://q1.qlogo.cn/g?b=qq&nk=" + uin + "&s=640";
        String uinAtRequest = uin;
        CoverLoader.loadRaw(url, 0.5f, texture -> {
            if (uinAtRequest.equals(appliedAvatarUin)) {
                applyAvatarTexture(texture);
            }
        });
    }

    private static void applyAvatarTexture(TextureRef texture) {
        setIconSized("avatar-button", texture);
        setIconSized("profile-avatar", texture);
    }

    /** 按元素测量尺寸设置圆角图标（头像、二维码、播放栏封面共用）。 */
    private static void setIconSized(String id, TextureRef texture) {
        setIconSized(id, texture, true);
    }

    /** 设置图标；{@code rounded=false} 时忽略容器圆角，用于必须保持直角的二维码。 */
    private static void setIconSized(String id, TextureRef texture, boolean rounded) {
        UiElement box = find(id);
        if (box == null || box.width() <= 0f) {
            return;
        }
        // 图标与盒子严格同尺寸，圆角在绘制纹理时用 SDF 裁出；不再给容器开 clip-rounded。
        // 走容器圆角裁剪时，封面加载后会触发“整帧快照 + 圆角回填”，把盒子底色带到封面边缘，
        // 表现为 player-cover 的背景看起来下移（未显示封面时没有子节点，不会走这条路径）。
        float size = Math.min(box.width(), box.height());
        box.setStyle(box.inlineStyle().toBuilder().set(Styles.CLIP_ROUNDED, false).build());
        Radii radii = rounded ? box.computedStyle().get(Styles.RADIUS) : Radii.ZERO;
        box.clearChildren();
        box.addChild(new RoundedTextureIcon(texture, size, radii));
    }

    // ---------------------------------------------------------------- 登录

    public static Signal<Boolean> loginVisible() {
        return LOGIN_VISIBLE;
    }

    public static Signal<Boolean> qrOpen() {
        return QR_OPEN;
    }

    public static Signal<Boolean> cookieOpen() {
        return COOKIE_OPEN;
    }

    public static Signal<String> cookieText() {
        return COOKIE_TEXT;
    }

    /** 二维码登录：先获取二维码图片，再由 {@link #tickPlayer()} 轮询其状态。 */
    public static void openQrLogin() {
        QR_OPEN.set(true);
        COOKIE_OPEN.set(false);
        qrCompleting = false;
        // 点击二维码图片即刷新：先清掉旧二维码，再获取新的。
        UiElement image = find("qr-image");
        if (image != null) {
            image.clearChildren();
        }
        setText("qr-status", "正在刷新二维码...");
        MusicLibrary.get().source().refreshQrImage().thenAccept(url ->
                Minecraft.getInstance().execute(() -> {
                    if (url == null || url.isBlank()) {
                        setText("qr-status", "获取二维码失败");
                        return;
                    }
                    CoverLoader.loadQr(url, texture -> setIconSized("qr-image", texture, false));
                    setText("qr-status", "请使用手机 QQ 扫码登录");
                    qrPollAt = 0L;
                }));
    }

    public static void openCookieLogin() {
        COOKIE_OPEN.set(true);
        QR_OPEN.set(false);
    }

    public static void submitCookieLogin() {
        String raw = COOKIE_TEXT.peek() == null ? "" : COOKIE_TEXT.peek().trim();
        if (raw.isEmpty()) {
            setText("cookie-status", "请输入完整 Cookie");
            return;
        }
        setText("cookie-status", "登录中...");
        MusicLibrary.get().loginWithCookie(raw).thenAccept(ok ->
                Minecraft.getInstance().execute(() -> {
                    if (!ok) {
                        setText("cookie-status", "cookie 无效（需包含 uin 和 qm_keyst）");
                        return;
                    }
                    COOKIE_OPEN.set(false);
                    COOKIE_TEXT.set("");
                    afterLogin();
                }));
    }

    /** 两种登录流程共用的收尾逻辑。 */
    private static void afterLogin() {
        loginEpoch++;
        loginChecking = false;
        lastLoginCheckAt = System.currentTimeMillis();
        MusicLibrary library = MusicLibrary.get();
        var saved = com.nana.musicplayer.music.LoginStore.load();
        if (saved != null && saved.uin() != null && !saved.uin().isBlank()) {
            com.nana.musicplayer.config.MusicPlayerConfig.setQqUin(saved.uin());
        }
        library.setLoggedIn(true);
        QR_OPEN.set(false);
        COOKIE_OPEN.set(false);
        qrCompleting = false;
        appliedAvatarUin = null;
        playlistsLoaded = false;
        PLAYLISTS.clear();
        selectedIndex = 0;
        updateProfile();
        loadPlaylists();
        // 登录完成：关闭个人资料卡片，交由正常的歌单刷新流程处理。
        closeProfile();
    }

    /** 面板打开时轮询二维码登录会话；同时同步登录按钮的可见性。 */
    private static void tickQrLogin() {
        LOGIN_VISIBLE.set(!loggedIn());
        if (!QR_OPEN.peek() || qrCompleting) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - qrPollAt < 800L) {
            return;
        }
        qrPollAt = now;
        MusicLibrary.get().source().pollLogin().thenAccept(state ->
                Minecraft.getInstance().execute(() -> {
                    if (!QR_OPEN.peek()) {
                        return;
                    }
                    switch (state) {
                        case SUCCESS -> {
                            setText("qr-status", "登录成功");
                            // 停止轮询：再次收到 DONE 会重复认证，
                            // 使手机端再次收到“已登录”通知。
                            qrCompleting = true;
                            // 手机确认后，凭据需要一点时间才可用；
                            // 立即调用 completeLogin 会失败。
                            java.util.concurrent.CompletableFuture
                                    .runAsync(() -> {
                                            },
                                            java.util.concurrent.CompletableFuture.delayedExecutor(
                                                    700, java.util.concurrent.TimeUnit.MILLISECONDS))
                                    .thenRun(() -> Minecraft.getInstance().execute(() -> {
                                        MusicLibrary.get().completeLogin().thenAccept(ok ->
                                                Minecraft.getInstance().execute(() -> {
                                                    if (!ok) {
                                                        qrCompleting = false;
                                                        setText("qr-status", "登录失败，请重试");
                                                        return;
                                                    }
                                                    afterLogin();
                                                }));
                                    }));
                        }
                        case SCANNED -> setText("qr-status", "已扫码，请在手机上确认");
                        case EXPIRED -> setText("qr-status", "二维码已过期，点击图片刷新");
                        case FAILED -> setText("qr-status", "登录失败，请重试");
                        default -> {
                        }
                    }
                }));
    }

    private static void setTime(String id, int seconds) {
        if (find(id) instanceof Label label) {
            label.text(String.format("%d:%02d", Math.max(0, seconds) / 60, Math.max(0, seconds) % 60));
        }
    }

    public static void openSettings() {
        closeMenu();
        closingSettings = false;
        placeSettingsCard();
        SETTINGS_OPEN.set(true);
        // 在打开按键页之前先显示当前按键绑定。
        refreshKeyChip();
        selectSettingsTab(SETTINGS_TAB.peek());
        ensureSettingsIndicator();
        UiElement card = find("settings-card");
        if (card != null) {
            card.stopAnimations();
            card.animate(Styles.OPACITY).from(0f).to(1f).duration(0.16f).ease(Easing.OUT_CUBIC).play();
            card.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.16f).ease(Easing.OUT_BACK).play();
        }
    }

    public static void closeSettings() {
        if (!SETTINGS_OPEN.peek() || closingSettings) {
            return;
        }
        cancelKeyCapture();
        closingSettings = true;
        ACCENT_PICKER_OPEN.set(false);
        closingAccentPicker = false;
        UiElement card = find("settings-card");
        if (card == null) {
            SETTINGS_OPEN.set(false);
            closingSettings = false;
            return;
        }
        card.stopAnimations();
        card.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        card.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    SETTINGS_OPEN.set(false);
                    closingSettings = false;
                    card.stopAnimations();
                    card.clearAnimatedStyle(Styles.OPACITY);
                    card.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    /** 立即收起设置卡片（不播放动画，窗口关闭时使用）。 */
    public static void hideSettings() {
        cancelKeyCapture();
        SETTINGS_OPEN.set(false);
        closingSettings = false;
        settingsIndicator = null;
    }

    /** 打开“关于”卡片，并同步显示当前模组版本。 */
    public static void openAbout() {
        closeMenu();
        closingAbout = false;
        placeAboutCard();
        setText("about-version", modVersion());
        ABOUT_OPEN.set(true);
        UiElement card = find("about-card");
        if (card != null) {
            card.stopAnimations();
            card.animate(Styles.OPACITY).from(0f).to(1f).duration(0.16f).ease(Easing.OUT_CUBIC).play();
            card.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.16f).ease(Easing.OUT_BACK).play();
        }
    }

    public static void closeAbout() {
        if (!ABOUT_OPEN.peek() || closingAbout) {
            return;
        }
        closingAbout = true;
        UiElement card = find("about-card");
        if (card == null) {
            ABOUT_OPEN.set(false);
            closingAbout = false;
            return;
        }
        card.stopAnimations();
        card.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        card.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    ABOUT_OPEN.set(false);
                    closingAbout = false;
                    card.stopAnimations();
                    card.clearAnimatedStyle(Styles.OPACITY);
                    card.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    /** 窗口直接关闭时立即收起关于卡片，不留下下一次打开的残留状态。 */
    public static void hideAbout() {
        ABOUT_OPEN.set(false);
        closingAbout = false;
    }

    /** 让关于卡片保持在窗口中央。 */
    private static void placeAboutCard() {
        UiElement card = find("about-card");
        if (card == null || card.parent() == null) {
            return;
        }
        UiElement parent = card.parent();
        if (parent.width() <= 0f || parent.height() <= 0f) {
            return;
        }
        // 卡片高度随内容变化，先测量再居中。
        card.measure(parent.width(), parent.height());
        float width = card.measuredWidth();
        float height = card.measuredHeight();
        if (width <= 0f || height <= 0f) {
            return;
        }
        var params = card.layoutParams();
        float left = (parent.width() - width) / 2f;
        float top = (parent.height() - height) / 2f;
        if (Math.abs(params.left - left) < 0.5f && Math.abs(params.top - top) < 0.5f) {
            return;
        }
        params.absolute = true;
        params.right = Float.NaN;
        params.bottom = Float.NaN;
        params.left = left;
        params.top = top;
        card.invalidateLayout();
    }

    private static String modVersion() {
        try {
            return net.neoforged.fml.ModList.get()
                    .getModContainerById(NanaMusicPlayer.MODID)
                    .map(container -> container.getModInfo().getVersion().toString())
                    .orElse("0.1.0");
        } catch (RuntimeException error) {
            return "0.1.0";
        }
    }

    /** 把歌词相关配置同步到设置界面的信号（颜色、渐变、字号等）。 */
    public static void refreshLyricSettings() {
        LYRIC_FOLLOW_COVER.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricFollowCover());
        LYRIC_GRADIENT.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricGradient());
        LYRIC_GRADIENT_WIDTH.set(
                com.nana.musicplayer.config.MusicPlayerConfig.lyricGradientWidth());
        LYRIC_GRADIENT_WIDTH_2.set(
                com.nana.musicplayer.config.MusicPlayerConfig.lyricGradientWidth2());
        LYRIC_PRESET.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricPreset());
        LYRIC_ALIGNMENT.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricAlignment());
        LYRIC_COLOR_HEX.set(String.format("#%06X",
                com.nana.musicplayer.config.MusicPlayerConfig.lyricColor() & 0xFFFFFF));
        LYRIC_FONT_SCALE.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricFontScale());
        LYRIC_TRANSLATION_SCALE.set(
                com.nana.musicplayer.config.MusicPlayerConfig.lyricTranslationScale());
        LYRIC_TRANSLATION_ALPHA.set(
                com.nana.musicplayer.config.MusicPlayerConfig.lyricTranslationAlpha());
        LYRIC_GLOW_RADIUS.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricGlowRadius());
        LYRIC_GLOW_STRENGTH.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricGlowStrength());
        LYRIC_OUTLINE_WIDTH.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricOutlineWidth());
        LYRIC_OUTLINE_OPACITY.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricOutlineOpacity());
        LYRIC_INNER_GLOW_WIDTH.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricInnerGlowWidth());
        LYRIC_INNER_GLOW_OPACITY.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricInnerGlowOpacity());
        LYRIC_UNSUNG_ALPHA.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricUnsungAlpha());
        LYRIC_CONTEXT_ALPHA.set(com.nana.musicplayer.config.MusicPlayerConfig.lyricContextAlpha());
        LYRIC_LINES.set((float) com.nana.musicplayer.config.MusicPlayerConfig.lyricLines());
        LYRIC_LINE_GAP.set((float) com.nana.musicplayer.config.MusicPlayerConfig.lyricLineGap());
        LYRIC_MAX_CHARS.set((float) com.nana.musicplayer.config.MusicPlayerConfig.lyricMaxChars());
    }

    /** 绑定辅助：把信号值写入配置，并同步到设置行的标签。 */
    private static void bindFloat(Signal<Float> signal, String labelId,
                                  java.util.function.Function<Float, String> format,
                                  java.util.function.Consumer<Float> setter) {
        lyricSubs.add(signal.subscribe(value -> {
            float v = value == null ? 0f : value;
            setter.accept(v);
            setText(labelId, format.apply(v));
        }));
        setText(labelId, format.apply(signal.peek() == null ? 0f : signal.peek()));
    }

    private static void bindLyricSettings() {
        if (lyricFollowSub != null) {
            lyricFollowSub.close();
        }
        if (lyricColorSub != null) {
            lyricColorSub.close();
        }
        if (lyricGradientSub != null) {
            lyricGradientSub.close();
        }
        if (lyricPresetSub != null) {
            lyricPresetSub.close();
        }
        if (lyricAlignmentSub != null) {
            lyricAlignmentSub.close();
        }
        lyricFollowSub = LYRIC_FOLLOW_COVER.subscribe(value ->
                com.nana.musicplayer.config.MusicPlayerConfig
                        .setLyricFollowCover(Boolean.TRUE.equals(value)));
        lyricGradientSub = LYRIC_GRADIENT.subscribe(value ->
                com.nana.musicplayer.config.MusicPlayerConfig
                        .setLyricGradient(Boolean.TRUE.equals(value)));
        lyricPresetSub = LYRIC_PRESET.subscribe(value ->
                com.nana.musicplayer.config.MusicPlayerConfig.setLyricPreset(value));
        lyricAlignmentSub = LYRIC_ALIGNMENT.subscribe(value ->
                com.nana.musicplayer.config.MusicPlayerConfig.setLyricAlignment(value));
        lyricColorSub = LYRIC_COLOR_HEX.subscribe(PlayerWindow::onLyricColorChanged);

        lyricSubs.forEach(io.github.ssbaxys.lumina.reactive.Subscription::close);
        lyricSubs.clear();

        // 数值控件的绑定：订阅会被加入 lyricSubs，下次重建时统一关闭释放。
        bindFloat(LYRIC_FONT_SCALE, "lyricFontScale-value",
                v -> String.format("%.1fx", v),
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricFontScale(v));
        bindFloat(LYRIC_TRANSLATION_SCALE, "lyricTranslationScale-value",
                v -> String.format("%.1fx", v),
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricTranslationScale(v));
        bindFloat(LYRIC_TRANSLATION_ALPHA, "lyricTranslationAlpha-value",
                v -> Math.round(v * 100f) + "%",
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricTranslationAlpha(v));
        bindFloat(LYRIC_GLOW_RADIUS, "lyricGlowRadius-value",
                v -> Math.round(v) + " px",
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricGlowRadius(v));
        bindFloat(LYRIC_GLOW_STRENGTH, "lyricGlowStrength-value",
                v -> Math.round(v * 100f) + "%",
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricGlowStrength(v));
        bindFloat(LYRIC_GRADIENT_WIDTH, "lyricGradientWidth-value",
                v -> String.format("%.1f 字", v),
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricGradientWidth(v));
        bindFloat(LYRIC_GRADIENT_WIDTH_2, "lyricGradientWidth2-value",
                v -> String.format("%.1f 字", v),
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricGradientWidth2(v));
        bindFloat(LYRIC_OUTLINE_WIDTH, "lyricOutlineWidth-value",
                v -> String.format("%.1f px", v),
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricOutlineWidth(v));
        bindFloat(LYRIC_OUTLINE_OPACITY, "lyricOutlineOpacity-value",
                v -> Math.round(v * 100f) + "%",
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricOutlineOpacity(v));
        bindFloat(LYRIC_INNER_GLOW_WIDTH, "lyricInnerGlowWidth-value",
                v -> String.format("%.1f px", v),
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricInnerGlowWidth(v));
        bindFloat(LYRIC_INNER_GLOW_OPACITY, "lyricInnerGlowOpacity-value",
                v -> Math.round(v * 100f) + "%",
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricInnerGlowOpacity(v));
        bindFloat(LYRIC_UNSUNG_ALPHA, "lyricUnsungAlpha-value",
                v -> Math.round(v * 100f) + "%",
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricUnsungAlpha(v));
        bindFloat(LYRIC_CONTEXT_ALPHA, "lyricContextAlpha-value",
                v -> Math.round(v * 100f) + "%",
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricContextAlpha(v));
        bindFloat(LYRIC_LINES, "lyricLines-value",
                v -> Math.round(v) + " 行",
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricLines(Math.round(v)));
        bindFloat(LYRIC_LINE_GAP, "lyricLineGap-value",
                v -> Math.round(v) + " px",
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricLineGap(Math.round(v)));
        bindFloat(LYRIC_MAX_CHARS, "lyricMaxChars-value",
                v -> Math.round(v) + " 字",
                v -> com.nana.musicplayer.config.MusicPlayerConfig.setLyricMaxChars(Math.round(v)));
        bindFloat(BACKGROUND_BLUR, "backgroundBlur-value",
                v -> Math.round(v * 100f) + "%",
                v -> {
                    com.nana.musicplayer.config.MusicPlayerConfig.setBackgroundBlur(v);
                    BackgroundManager.invalidate();
                    // 保留现有图层（丢弃图层会让旧图层仍然可见并盖住新纹理）；
                    // 刷新只替换其纹理。
                    BackgroundManager.refreshCardBackground();
                });
    }

    /** 规范化歌词颜色输入，并持久化完整的 #RRGGBB 值。 */
    private static void onLyricColorChanged(String value) {
        if (lyricColorGuard) {
            return;
        }
        String raw = value == null ? "" : value;
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < raw.length() && hex.length() < 6; i++) {
            char c = raw.charAt(i);
            if (Character.digit(c, 16) >= 0) {
                hex.append(c);
            }
        }
        String cleaned = "#" + hex;
        if (!cleaned.equalsIgnoreCase(raw)) {
            lyricColorGuard = true;
            LYRIC_COLOR_HEX.set(cleaned);
            lyricColorGuard = false;
        }
        if (hex.length() == 6) {
            com.nana.musicplayer.config.MusicPlayerConfig
                    .setLyricColor(Integer.parseInt(hex.toString(), 16));
        }
    }

    /** 把配置中的颜色同步到色块预览。 */
    private static void updateLyricColorPreview() {
        UiElement swatch = find("lyric-color-preview");
        if (swatch == null) {
            return;
        }
        int color = com.nana.musicplayer.config.MusicPlayerConfig.lyricColor();
        swatch.setStyle(swatch.inlineStyle().toBuilder()
                .set(Styles.BACKGROUND, Brush.solid(0xFF000000 | (color & 0xFFFFFF)))
                .build());
    }

    public static void refreshPlayLog() {
        java.util.List<String> raw = com.nana.musicplayer.client.DebugLog.recent(200);
        // 日志标签用 Lumina 绘制，换行也必须使用当前界面字体。
        var font = LuminaFonts.current();
        UiElement list = find("settings-log-list");
        float available = list == null || list.width() <= 16f ? 200f : list.width() - 16f;
        int maxWidth = Math.max(40, Math.round(available / logFontScale()));
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String line : raw) {
            lines.addAll(wrapLogLine(font, line, maxWidth));
        }
        int start = Math.max(0, lines.size() - LOG_LINES);
        for (int i = 0; i < LOG_LINES; i++) {
            if (find("settings-log-" + i) == null) {
                continue;   // markup 中的行数少于 LOG_LINES
            }
            int index = start + i;
            String text = index >= 0 && index < lines.size() ? lines.get(index) : "";
            setText("settings-log-" + i, text);
        }
    }

    /** 从外部 CSS 读取日志行的字号（以最后一条 .settings-log-line 规则为准）。 */
    private static float logFontScale() {
        float fallback = 0.62f;
        try {
            String css = UiFiles.read("ui/player_main.css");
            java.util.regex.Matcher rule = java.util.regex.Pattern
                    .compile("\\.settings-log-line\\s*\\{([^}]*)\\}").matcher(css);
            float value = fallback;
            while (rule.find()) {
                java.util.regex.Matcher font = java.util.regex.Pattern
                        .compile("font-size\\s*:\\s*([0-9.]+)").matcher(rule.group(1));
                if (font.find()) {
                    value = Float.parseFloat(font.group(1));
                }
            }
            return value > 0.05f ? value : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    /** 把一行日志折行，使其适应面板宽度。 */
    private static java.util.List<String> wrapLogLine(net.minecraft.client.gui.Font font,
                                                      String line, int maxWidth) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (line == null || line.isEmpty()) {
            out.add("");
            return out;
        }
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            current.append(c);
            if (font.width(current.toString()) > maxWidth) {
                current.setLength(current.length() - 1);
                if (current.length() > 0) {
                    out.add(current.toString());
                }
                current.setLength(0);
                current.append(c);
            }
        }
        if (current.length() > 0) {
            out.add(current.toString());
        }
        return out;
    }

    public static void clearPlayLog() {
        com.nana.musicplayer.client.DebugLog.clear();
        refreshPlayLog();
    }

    static void attach(MarkupView view) {
        root = view;
        bindFontSettings();
        if (!debugBound) {
            debugBound = true;
            DEBUG_LOG.subscribe(value ->
                    com.nana.musicplayer.client.DebugLog.setEnabled(Boolean.TRUE.equals(value)));
            WEATHER_EFFECTS_ENABLED.subscribe(value ->
                    com.nana.musicplayer.config.MusicPlayerConfig.setWeatherEffectsEnabled(
                            Boolean.TRUE.equals(value)));
            FOLLOW_GAME_ZOOM.subscribe(value -> {
                if (!refreshingZoom) {
                    onZoomChanged();
                }
            });
            CUSTOM_ZOOM.subscribe(value -> {
                if (!refreshingZoom) {
                    // 仅作预览：“应用”按钮才会提交该值。
                    setText("customZoom-value", String.format("%.2fx", value));
                }
            });
            APP_TITLE.subscribe(value -> {
                String limited = TextWidthLimit.limit(value, 12f);
                if (!limited.equals(value == null ? "" : value)) {
                    APP_TITLE.set(limited);
                }
            });
            SONG_PRELOAD.subscribe(value -> {
                if (!refreshingSongPreload) {
                    com.nana.musicplayer.config.MusicPlayerConfig.setPreloadEnabled(
                            Boolean.TRUE.equals(value));
                }
            });
            MILLION_PLAYLIST_ENABLED.subscribe(value -> {
                if (!refreshingRecommendPlaylists) {
                    boolean enabled = Boolean.TRUE.equals(value);
                    com.nana.musicplayer.config.MusicPlayerConfig.setMillionPlaylistEnabled(enabled);
                    onRecommendPlaylistSettingChanged(true, enabled);
                }
            });
            DAILY30_PLAYLIST_ENABLED.subscribe(value -> {
                if (!refreshingRecommendPlaylists) {
                    boolean enabled = Boolean.TRUE.equals(value);
                    com.nana.musicplayer.config.MusicPlayerConfig.setDaily30PlaylistEnabled(enabled);
                    onRecommendPlaylistSettingChanged(false, enabled);
                }
            });
        }
        refreshingSongPreload = true;
        SONG_PRELOAD.set(com.nana.musicplayer.config.MusicPlayerConfig.preloadEnabled());
        refreshingSongPreload = false;
        refreshingRecommendPlaylists = true;
        MILLION_PLAYLIST_ENABLED.set(
                com.nana.musicplayer.config.MusicPlayerConfig.millionPlaylistEnabled());
        DAILY30_PLAYLIST_ENABLED.set(
                com.nana.musicplayer.config.MusicPlayerConfig.daily30PlaylistEnabled());
        refreshingRecommendPlaylists = false;
        refreshingZoom = true;
        FOLLOW_GAME_ZOOM.set(com.nana.musicplayer.config.MusicPlayerConfig.followGameguiZoom());
        CUSTOM_ZOOM.set(com.nana.musicplayer.config.MusicPlayerConfig.customZoomScale());
        refreshingZoom = false;
        setText("customZoom-value", String.format("%.2fx", CUSTOM_ZOOM.peek()));
        APP_TITLE.set(com.nana.musicplayer.config.MusicPlayerConfig.appTitle());
        setText("app-title", APP_TITLE.peek());
        ACCENT_PICKER_OPEN.set(false);
        closingAccentPicker = false;
        ACCENT_PICKER_COLOR.set(0xFF000000
                | com.nana.musicplayer.config.MusicPlayerConfig.uiAccentCustomColor());
        syncAccentSwatches();
        WEATHER_EFFECTS_ENABLED.set(
                com.nana.musicplayer.config.MusicPlayerConfig.weatherEffectsEnabled());
        // 元素是全新的：强制每帧同步重新绘制图标和正在播放文本。
        shownPlaying = null;
        if (playIconTransition != null) {
            playIconTransition.stop();
            playIconTransition = null;
        }
        shownMode = null;
        shownMuted = null;
        shownSongMid = null;
        shownCoverMid = null;
        shownCoverWidth = 0f;
        shownPlayingMid = null;
        shownCloseHover = null;
        Toast.reset();
        // 重建后的 markup 拥有全新元素：丢弃旧的发现列表引用。
        discoverList = null;
        discoverHighlight = null;
        tabHighlight = null;
        railHighlight = null;
        addToPlaylistList = null;
        closingAddToPlaylist = false;
        SHARE_MENU_OPEN.set(false);
        SHARE_CARD_OPEN.set(false);
        SHARE_QUERY.set("");
        SHARE_PLAYERS.clear();
        shareList = null;
        shareSelected = null;
        shareSong = null;
        sharePlayersLoaded = false;
        closingShareCard = false;
        closingShareMenu = false;
        lastShareQuery = "";
        shareHoverStart = 0L;
        shareMenuLeaveAt = 0L;
        CacheSettings.reset();
        SETTINGS_OPEN.set(false);
        ABOUT_OPEN.set(false);
        closingAbout = false;
        skipPageSlide = true;
        if (SearchPanel.searchMode().peek()) {
            // 恢复搜索界面：隐藏主列表与房间页（数据由 SearchPanel.ensure 填充）。
            setMainVisible(false);
            MusicRoomPanel.forgetPage();
        } else {
            if ("discover".equals(rememberedListTab)) {
                showDiscoverQuiet();
            } else {
                showPlaylistsQuiet();
            }
            updateListTabs();
        }
        skipPageSlide = false;
        SETTINGS_LYRIC.set(false);
        SETTINGS_PLAYLIST.set(false);
        daily30Focused = false;
        shownLyricPreview = -1;
        closingSettings = false;
        settingsIndicator = null;
        DEBUG_LOG.set(com.nana.musicplayer.client.DebugLog.enabled());
        bindLyricSettings();
        refreshLyricSettings();
        BackgroundManager.reset();
        BackgroundManager.refreshBackgroundSettings();
        BackgroundManager.refreshCardBackground();
        WeatherManager.attach();
        SearchPanel.reset();
        shownQuality = null;
        breathStep = -1;
        shownLyrics = null;
        songList = null;
        playlistList = null;
        playlistHighlight = null;
        songHighlight = null;
        seekBar = null;
        nowLoadingSpinner = null;
        queueList = null;
        shownQueueVersion = -1;
        QUEUE_OPEN.set(false);
        queueClosing = false;
        queueSlideWaiting = false;
        queueSlideAnimating = false;
        queueSlideCurrent = 0f;
        queueSlideDistance = 0f;
        messageList = null;
        shownMessageVersion = -1;
        messageBadge = null;
        messageBadgeTooltip = null;
        MESSAGE_OPEN.set(false);
        messageClosing = false;
        messageSlideWaiting = false;
        messageSlideAnimating = false;
        messageSlideCurrent = 0f;
        messageSlideDistance = 0f;
        restorePending = rememberedPlaylist >= 0;
        MusicLibrary.get().setLoggedIn(loggedIn());
        cachedTimeSlot = -1f;   // 重建后字体度量可能不同
        // 预加载“喜欢”列表以确定爱心状态，并在结果到达后重绘列表：
        // 否则爱心会一直停留在最初的灰色状态，直到别的事件触发重绘。
        MusicLibrary.get().likeSongs().thenAccept(liked -> Minecraft.getInstance().execute(() -> {
            if (songList != null) {
                songList.refresh();
            }
            if (discoverList != null) {
                discoverList.refresh();
            }
        }));
        // 优先使用缓存的 VIP 状态；只有缓存变旧时才重新检查。
        if (loggedIn()) {
            Boolean cachedVip = MusicLibrary.get().cachedVip();
            if (cachedVip != null) {
                VIP.set(cachedVip);
            }
            if (!MusicLibrary.get().vipFresh(VIP_TTL_MS)) {
                MusicLibrary.get().checkVipKind().thenAccept(kind ->
                        Minecraft.getInstance().execute(() -> applyVip(kind)));
            }
        }
        if (find("settings-log-scroll") instanceof io.github.ssbaxys.lumina.widget.ScrollPanel panel) {
            panel.barHidden(true);
        }
        ensureTabHighlight();
        ensureRailHighlight();
        ensureLists();
        ensureDiscoverList();
        ensureMessageBadge();
        ensureFontControls();
        SearchPanel.ensure();
        // 立即应用真实的播放控制状态，避免第一帧显示占位播放图标后再翻转。
        syncTransportIcons();
        installTooltips();
        appliedAvatarUin = null;
        if (!playlistsLoaded) {
            playlistsLoaded = true;
            loadPlaylists();
        } else {
            refreshLists();
            // 只有“最近播放”需要重新加载（顺序会变化）；其他歌单沿用已有列表，
            // 避免每次打开窗口都重建。
            if (selectedIndex >= 0 && selectedIndex < PLAYLISTS.size()
                    && (SONGS.isEmpty() || RecentSongs.PLAYLIST_ID
                    .equals(PLAYLISTS.get(selectedIndex).id()))) {
                loadSongs(selectedIndex, true);
            }
        }
        // 等所有宿主元素就绪后再恢复记忆的房间页（搜索状态下不恢复）。
        if (!SearchPanel.searchMode().peek()) {
            MusicRoomPanel.restoreOnAttach();
        }
    }

    /** 仅图标控件的提示文本（统一使用白色卡片样式）。 */
    private static void installTooltips() {
        tooltip("close-icon", "关闭");
        tooltip("search-button", "搜索");
        tooltip("main-button", "主页");
        tooltip("room-button", "音乐房间");
        UiElement messageButton = find("message-button");
        messageTooltip = messageButton == null ? null
                : HoverTip.install(messageButton, MessageCenter.tooltipText());
        messageBadgeTooltip = messageBadge == null ? null
                : HoverTip.install(messageBadge, MessageCenter.tooltipText());
        tooltip("message-clear", "清空消息");
        tooltip("hamburger-button", "菜单");

        tooltip("btn-mode", "播放模式");
        tooltip("btn-prev", "上一首");
        tooltip("btn-play", "播放 / 暂停");
        tooltip("btn-next", "下一首");
        tooltip("btn-volume", "音量");
        tooltip("btn-queue", "播放队列");
        tooltip("btn-quality", "音质\nRQ / HQ / SQ");
        tooltip("btn-lyrics", "歌词开关");
        tooltip("jump-playing", "定位正在播放\n歌曲所在位置");
        tooltip("room-action-invite", "邀请玩家");
        tooltip("room-action-songs", "房间歌曲\n显示 / 隐藏房间歌曲列表");
        tooltip("room-action-leave", "退出房间");
        tooltip("room-join", "申请加入该房间，需要房主审批");
        tooltip("room-name-edit", "修改房间名称");
        tooltip("search-back", "返回到歌曲搜索结果");

        tooltip("daily30-id-input","playlist/xxx");
        tooltip("","");
        tooltip("background-clear", "清除背景");
        tooltip("background-pick", "选择背景图片");
    }

    /** 刷新通知按钮悬浮文本：有未读显示数量，没有未读显示空状态。 */
    private static void tickMessageTooltip() {
        if (messageTooltip == null && messageBadgeTooltip == null) {
            return;
        }
        String text = MessageCenter.tooltipText();
        if (messageTooltip != null && !text.equals(messageTooltip.text())) {
            messageTooltip.text(text);
        }
        if (messageBadgeTooltip != null && !text.equals(messageBadgeTooltip.text())) {
            messageBadgeTooltip.text(text);
        }
    }

    /**
     * 创建覆盖在主窗口上的未读气泡交互层。
     *
     * <p>插入到天气前景宿主之后、设置及各类弹窗之前：这样气泡位于主内容之上，
     * 但打开设置等弹窗时会被弹窗遮罩自然盖住。窗口重建时由 {@code attach} 重置引用。</p>
     */
    private static void ensureMessageBadge() {
        if (messageBadge != null) {
            return;
        }
        UiElement window = find("window");
        if (window == null) {
            return;
        }
        MessageBadge badge = new MessageBadge();
        badge.absolute(0f, 0f);
        badge.width(Dim.FILL);
        badge.height(Dim.FILL);
        UiElement weatherOverlay = find("weather-overlay-host");
        int index = window.children().size();
        if (weatherOverlay != null) {
            int hostIndex = window.children().indexOf(weatherOverlay);
            if (hostIndex >= 0) {
                index = hostIndex + 1;
            }
        }
        window.addChild(index, badge);
        messageBadge = badge;
    }

    /**
     * 拖拽未读气泡期间暂停通知按钮的悬浮提示。
     *
     * <p>Lumina 的 Tooltip 默认会在按下后的鼠标移动中重新计时显示；拖拽时提高延迟并
     * 主动隐藏，松手后恢复，避免提示跟着气泡走。</p>
     */
    static void setMessageBadgeDragging(boolean dragging) {
        if (dragging) {
            io.github.ssbaxys.lumina.widget.Tooltips.hideAll();
        }
        suppressNotificationTooltip(messageBadgeTooltip, dragging);
        suppressNotificationTooltip(messageTooltip, dragging);
    }

    /** 拖拽时暂停一个通知提示，松手后恢复默认悬停延迟。 */
    private static void suppressNotificationTooltip(Tooltip tip, boolean suppressed) {
        if (tip == null) {
            return;
        }
        tip.hide();
        tip.delay(suppressed ? 1000f : 0.35f);
    }

    /** 同步未读气泡的数量、可见性与锚点。 */
    private static void tickMessageBadge() {
        if (messageBadge == null) {
            ensureMessageBadge();
            if (messageBadge == null) {
                return;
            }
        }
        int unread = MessageCenter.unreadCount();
        messageBadge.setCount(unread);
        boolean visible = unread > 0;
        messageBadge.setVisible(visible);
        if (!visible) {
            return;
        }
        UiElement messageButton = find("message-button");
        if (messageButton == null) {
            messageBadge.setVisible(false);
            return;
        }
        messageBadge.setAnchor(
                messageButton.screenX() - messageBadge.screenX() + messageButton.width() - 3f,
                messageButton.screenY() - messageBadge.screenY() + 0.5f);
    }

    private static void tooltip(String id, String text) {
        UiElement element = find(id);
        if (element != null) {
            HoverTip.install(element, text);
        }
    }

    /** 创建发现（猜你喜欢）列表并加载第一批推荐。 */
    private static void ensureDiscoverList() {
        UiElement host = find("discover-songs-host");
        if (host == null || discoverList != null) {
            return;
        }
        discoverList = new VirtualList<>(SONG_ROW_HEIGHT, PlayerWindow::paintSongRow);
        discoverList.width(Dim.FILL);
        discoverList.height(Dim.FILL);
        discoverList.grow(1f);
        discoverList.zebra(false);
        discoverList.rowChrome(false);
        discoverList.emptyText("正在加载推荐…");
        discoverList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f));
        discoverList.onActivate(PlayerWindow::playDiscoverSong);
        discoverList.activateOnClick(true);
        discoverList.items(DISCOVER_SONGS);
        host.addChild(discoverList);

        discoverHighlight = new PlaylistSelectionHighlight(discoverList);
        discoverHighlight.absolute(0f, 0f);
        discoverHighlight.width(Dim.FILL);
        discoverHighlight.height(Dim.FILL);
        discoverHighlight.index(-1);
        host.addChild(0, discoverHighlight);

        // 复用内存中已有的批次：重新打开窗口时不要再次请求。
        if (DISCOVER_SONGS.isEmpty()) {
            loadDiscover();
        } else {
            discoverList.refresh();
        }
    }

    /** 用新一批推荐替换发现列表。 */
    public static void refreshDiscover() {
        DISCOVER_SONGS = List.of();
        if (discoverList != null) {
            discoverList.items(DISCOVER_SONGS);
            discoverList.select(-1);
            discoverList.emptyText("正在加载推荐…");
            discoverList.refresh();
        }
        discoverLoading = false;
        loadDiscover();
    }

    /** 获取一批推荐歌曲。 */
    private static void loadDiscover() {
        if (discoverLoading) {
            return;
        }
        discoverLoading = true;
        MusicLibrary.get().source().fetchGuessRecommend().whenComplete((songs, error) ->
                Minecraft.getInstance().execute(() -> {
                    discoverLoading = false;
                    DISCOVER_SONGS = songs == null ? List.of() : List.copyOf(songs);
                    if (discoverList != null) {
                        discoverList.items(DISCOVER_SONGS);
                        discoverList.select(-1);
                        if (DISCOVER_SONGS.isEmpty()) {
                            discoverList.emptyText(error == null ? "暂无推荐" : "推荐加载失败");
                        }
                        discoverList.refresh();
                    }
                }));
    }

    /** 预取一批到 DISCOVER_NEXT，使批次切换立即完成。 */
    private static void prefetchDiscover() {
        if (discoverPrefetching || !DISCOVER_NEXT.isEmpty()) {
            return;
        }
        discoverPrefetching = true;
        MusicLibrary.get().source().fetchGuessRecommend().whenComplete((songs, error) ->
                Minecraft.getInstance().execute(() -> {
                    discoverPrefetching = false;
                    if (error == null && songs != null && !songs.isEmpty()) {
                        DISCOVER_NEXT = List.copyOf(songs);
                    }
                }));
    }

    /** 换入预取批次并开始播放其第一首。 */
    private static void rolloverDiscover() {
        if (DISCOVER_NEXT.isEmpty()) {
            return;
        }
        DISCOVER_SONGS = DISCOVER_NEXT;
        DISCOVER_NEXT = List.of();
        lastDiscoverIndex = -1;
        if (discoverList != null) {
            discoverList.items(DISCOVER_SONGS);
            discoverList.select(-1);
            discoverList.scrollTo(0f, false);
            discoverList.refresh();
        }
        var controller = MusicLibrary.get().controller();
        controller.setQueue("discover", "发现", DISCOVER_SONGS);
        controller.playAt(0);
        prefetchDiscover();
    }

    /** 当前队列为发现批次且正处于最后一首时为 true。 */
    private static boolean onDiscoverLastSong() {
        var controller = MusicLibrary.get().controller();
        return "discover".equals(controller.currentPlaylistId())
                && !DISCOVER_SONGS.isEmpty()
                && controller.currentIndex() == DISCOVER_SONGS.size() - 1;
    }

    /** 每帧：在批次末尾附近预取，播放绕回第一首后切换到下一批。 */
    private static void tickDiscover() {
        var controller = MusicLibrary.get().controller();
        boolean onDiscover = "discover".equals(controller.currentPlaylistId());
        if (!onDiscover || DISCOVER_SONGS.isEmpty()) {
            lastDiscoverIndex = -1;
        } else if (onDiscoverLastSong()) {
            prefetchDiscover();
        }

        if (discoverHighlight != null) {
            SongInfo playing = controller.startedSong();
            int current = onDiscover && playing != null
                    ? DISCOVER_SONGS.indexOf(playing) : -1;
            discoverHighlight.index(current);
            if (discoverList != null && discoverList.selectedIndex() != current) {
                discoverList.select(-1);
            }
        }

        // 自动播放已绕回第一首：切换批次。
        if (onDiscover && !DISCOVER_NEXT.isEmpty()
                && controller.currentIndex() == 0 && lastDiscoverIndex == DISCOVER_SONGS.size() - 1) {
            rolloverDiscover();
        }
        lastDiscoverIndex = onDiscover ? controller.currentIndex() : -1;
    }

    /** 以推荐列表作为播放队列播放某首推荐歌曲。 */
    private static void playDiscoverSong(SongInfo song) {
        int index = DISCOVER_SONGS.indexOf(song);
        if (index < 0) {
            return;
        }
        if (clickedLike(song, discoverList, index)) {
            toggleLike(song);
            return;
        }
        if (clickedMore(song, discoverList, index)) {
            var ui = uiRoot();
            if (ui != null) {
                openSongMenu(ui.mouseX(), ui.mouseY(), song, null);
            }
            return;
        }
        if (MusicRoomPanel.isMember() && !MusicRoomPanel.isMyRoomHost()) {
            Toast.show("房间内请使用房间歌曲列表播放");
            return;
        }
        Boolean playable = com.nana.musicplayer.music.PlayableCache.get(song.mid());
        if (Boolean.FALSE.equals(playable)) {
            Toast.show("这首歌暂时无法播放哦");
            return;
        }
        if (song.vipOnly() && !loggedIn()) {
            Toast.show("需要VIP哦");
            return;
        }
        var controller = MusicLibrary.get().controller();
        controller.setQueue("discover", "发现", DISCOVER_SONGS);
        controller.playAt(index);
        if (discoverList != null) {
            discoverList.select(-1);
        }
        if (songList != null) {
            songList.select(-1);   // 当前激活的来源是发现列表
        }

    }

    /**
     * 播放栏加载占位：Lumina 的点状 Spinner，灰色。
     * 平时隐藏；加载时与 now-artist 文本二选一显示，位置保持在副标题那一行。
     */
    private static void ensureNowLoadingSpinner() {
        if (nowLoadingSpinner != null) {
            return;
        }
        UiElement host = find("player-meta");
        if (host == null) {
            return;
        }
        Spinner spinner = new Spinner(Spinner.Kind.DOTS, 10f);
        spinner.style(b -> b.set(Styles.ACCENT_COLOR, LOADING_DOTS_COLOR));
        spinner.setVisible(false);
        nowLoadingSpinner = spinner;
        host.addChild(spinner);
    }

    /** 创建自定义播放进度条（hover 时轨道加粗）。 */
    private static void ensureSeekBar() {
        if (seekBar != null) {
            return;
        }
        UiElement host = find("progress-host");
        if (host == null) {
            return;
        }
        seekBar = new SeekBar(POSITION);
        seekBar.width(Dim.FILL);
        seekBar.height(Dim.px(14));
        // 呼吸色每 125ms 才更新一档：给 0.2s 过渡，让两档之间平滑插值，避免一顿一顿。
        seekBar.setStyle(seekBar.inlineStyle().toBuilder()
                .set(Styles.ACCENT_COLOR, accentColor())
                .set(Styles.TRANSITION, io.github.ssbaxys.lumina.style.Transition.of(0.2f))
                .build());
        host.addChild(seekBar);
    }

    /** 创建消息卡片列表；普通文本卡片的高度会随折叠状态变化。 */
    private static void ensureMessageList() {
        if (messageList != null) {
            return;
        }
        UiElement host = find("message-list-host");
        if (host == null) {
            return;
        }
        UiElement layer = find("message-layer");
        if (layer != null) {
            // 滑动层只负责裁剪；面板圆角外等空白处的点击继续落到 backdrop 上关闭。
            layer.setHitTestable(false);
        }
        messageList = new MessageListView();
        messageList.width(Dim.FILL);
        messageList.height(Dim.FILL);
        messageList.grow(1f);
        host.addChild(messageList);
        refreshMessageList();
    }

    private static void refreshMessageList() {
        List<MessageCenter.Message> messages = MessageCenter.messages();
        setText("message-count", "共 " + messages.size() + " 条");
        if (messageList != null) {
            String previousTop = messageList.topId();
            boolean newTop = messages.isEmpty() || previousTop == null
                    || !previousTop.equals(messages.get(0).id());
            messageList.setMessages(messages, newTop);
        }
        shownMessageVersion = MessageCenter.version();
    }

    private static void ensureQueueList() {
        if (queueList != null) {
            return;
        }
        UiElement host = find("queue-list-host");
        if (host == null) {
            return;
        }
        UiElement layer = find("queue-layer");
        if (layer != null) {
            // 滑动层只负责裁剪；空白处（例如面板圆角外）的点击继续落到 backdrop 上关闭页面。
            layer.setHitTestable(false);
        }
        queueList = new VirtualList<>(QUEUE_ROW_HEIGHT, PlayerWindow::paintQueueRow);
        queueList.width(Dim.FILL);
        queueList.height(Dim.FILL);
        queueList.grow(1f);
        queueList.zebra(false);
        queueList.rowChrome(false);
        queueList.emptyText("播放队列为空");
        queueList.onActivate(PlayerWindow::activateQueueRow);
        queueList.activateOnClick(true);
        queueList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f));
        host.addChild(queueList);
        refreshQueueList();
    }

    /** 队列页的一行：歌名-歌手、VIP 标签，最右侧 close-circle 删除按钮。 */
    private static void paintQueueRow(Canvas canvas, SongInfo song, int index, float x, float y,
                                      float w, float h, VirtualList.RowState row) {
        if (row.hovered()) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(4f), Brush.solid(ROW_HOVER));
        }
        TextMetrics metrics = canvas.textMetrics();
        float iconX = x + w - QUEUE_CLOSE_SIZE - 4f;
        float iconY = y + (h - QUEUE_CLOSE_SIZE) / 2f;
        float textX = x + 6f;
        String badge = song.vipOnly() ? "VIP" : null;
        float badgeScale = QUEUE_FONT * 0.85f;
        float badgeTextWidth = badge == null ? 0f : metrics.width(badge) * badgeScale;
        float badgeBoxWidth = badge == null ? 0f : badgeTextWidth + 4f;
        float textRight = iconX - 4f - (badge == null ? 0f : badgeBoxWidth + 4f);
        float maxWidth = Math.max(10f, textRight - textX) / QUEUE_FONT;
        String label = fit(metrics, queueLabel(song), maxWidth);
        float line = metrics.lineHeight() * QUEUE_FONT;
        boolean playing = song.mid().equals(playingMid());
        canvas.save();
        canvas.translate(textX, y + (h - line) / 2f);
        canvas.scale(QUEUE_FONT, QUEUE_FONT);
        canvas.drawText(label, 0f, 0f, playing ? QUEUE_PLAYING_COLOR : TEXT_COLOR, false);
        canvas.restore();
        if (badge != null) {
            float labelWidth = Math.min(metrics.width(label) * QUEUE_FONT,
                    maxWidth * QUEUE_FONT);
            float badgeX = textX + labelWidth + 4f;
            float badgeLine = metrics.lineHeight() * badgeScale;
            float badgeY = y + (h - badgeLine) / 2f;
            canvas.fillRoundRect(badgeX - 2f, badgeY - 1f, badgeBoxWidth, badgeLine + 2f,
                    Radii.all(2f), Brush.solid(0x20000000));
            canvas.save();
            canvas.translate(badgeX, badgeY);
            canvas.scale(badgeScale, badgeScale);
            canvas.drawText(badge, 0f, 0f, VIP_BADGE_COLOR, false);
            canvas.restore();
        }
        if (queueIconHovered(iconX, iconY)) {
            canvas.fillRoundRect(iconX - 2f, iconY - 2f, QUEUE_CLOSE_SIZE + 4f,
                    QUEUE_CLOSE_SIZE + 4f, Radii.all(5f), Brush.solid(0x12000000));
        }
        canvas.drawTexture(IconTextures.ref(CLOSE_CIRCLE_ICON), iconX, iconY,
                QUEUE_CLOSE_SIZE, QUEUE_CLOSE_SIZE, 0xFFFFFFFF);
    }

    private static String queueLabel(SongInfo song) {
        String title = song.title() == null || song.title().isEmpty() ? "未知歌曲" : song.title();
        String artist = song.artist() == null || song.artist().isEmpty() ? "未知歌手" : song.artist();
        return title + "-" + artist;
    }

    /** 根据控制器里的当前队列重建队列页（保持队列原顺序）；不触碰真实歌单。 */
    private static void refreshQueueList() {
        var controller = MusicLibrary.get().controller();
        List<SongInfo> queue = controller.queue();
        String sourceName = queueSourceName(controller);
        setText("queue-title", sourceName.isEmpty() ? "正在播放" : "正在播放·" + sourceName);
        setText("queue-count", "共 " + queue.size() + " 首");
        if (queueList != null) {
            queueList.items(queue);
            queueList.select(-1);
        }
        shownQueueVersion = controller.queueVersion();
    }

    /** 当前队列来源显示名；只返回明确的队列名称，没有名称时返回空字符串。 */
    private static String queueSourceName(com.nana.musicplayer.music.PlaybackController controller) {
        String source = controller.currentQueueSourceName();
        return source == null ? "" : source.strip();
    }

    /**
     * 队列列表点击：点在 close-circle 上删除该队列项；点在其他位置只播放这首队列歌曲，
     * 不修改队列/歌单，也不关闭队列页。
     */
    private static void activateQueueRow(SongInfo song) {
        if (queueList == null) {
            return;
        }
        int index = queueIndexAt();
        if (index >= 0) {
            var controller = MusicLibrary.get().controller();
            if (queueRemoveClicked(index)) {
                if (MusicRoomPanel.isMember() && "__room__".equals(controller.currentPlaylistId())) {
                    if (!MusicRoomPanel.canAddSongs()) {
                        Toast.show("你没有删除歌曲的权限哦");
                    } else {
                        MusicRoomPanel.removeSongFromRoom(song);
                    }
                } else {
                    controller.removeFromQueue(index);
                    refreshQueueList();
                }
            } else if (!MusicRoomPanel.can(
                    com.nana.musicplayer.network.Payloads.PlaybackAction.PLAY)) {
                Toast.show("你没有播放的权限哦");
            } else {
                // 只播放点击的队列歌曲，不改队列、不关闭队列页。
                if (Boolean.FALSE.equals(com.nana.musicplayer.music.PlayableCache.get(song.mid()))) {
                    Toast.show("这首歌暂时无法播放");
                } else if (song.vipOnly() && !loggedIn()) {
                    Toast.show("需要VIP哦");
                } else if (MusicRoomPanel.isMember() && !MusicRoomPanel.isMyRoomHost()) {
                    // 队员在房间队列页点歌同样只播单曲，不改变队列位置。
                    controller.playSingle(song);
                } else {
                    controller.playAt(index);
                }
            }
        }
        queueList.select(-1);
    }

    /** 鼠标所在的队列行号（计入滚动偏移）。 */
    private static int queueIndexAt() {
        var ui = uiRoot();
        if (ui == null || queueList == null) {
            return -1;
        }
        float y = ui.mouseY() - queueList.screenY() - queueList.padding().top()
                + queueList.scrollOffset();
        int index = (int) Math.floor(y / queueList.rowHeight());
        return index < 0 || index >= queueList.items().size() ? -1 : index;
    }

    /** 鼠标是否落在某一行右侧的 close-circle 上。 */
    private static boolean queueRemoveClicked(int index) {
        var ui = uiRoot();
        if (ui == null || queueList == null || index < 0) {
            return false;
        }
        float rowHeight = queueList.rowHeight();
        float rowY = queueList.screenY() + queueList.padding().top()
                + index * rowHeight - queueList.scrollOffset();
        float rowW = queueList.width() - queueList.padding().horizontal() - 6f;
        // screenX() 不包含父元素的 translate：队列页滑入/滑出过程中要加上当前水平位移。
        float rowX = queueList.screenX() + queueSlideCurrent + queueList.padding().left();
        float iconRight = rowX + rowW - 4f;
        float iconLeft = iconRight - QUEUE_CLOSE_SIZE;
        float iconY = rowY + (rowHeight - QUEUE_CLOSE_SIZE) / 2f;
        float mouseX = ui.mouseX();
        float mouseY = ui.mouseY();
        return mouseX >= iconLeft - 3f && mouseX <= iconRight + 3f
                && mouseY >= iconY - 3f && mouseY <= iconY + QUEUE_CLOSE_SIZE + 3f;
    }

    /** 鼠标是否在 close-circle 图标上（用于只在图标本身显示 hover 底色）。 */
    private static boolean queueIconHovered(float iconX, float iconY) {
        var ui = uiRoot();
        if (ui == null || queueList == null) {
            return false;
        }
        float x = ui.mouseX() - queueList.screenX() - queueSlideCurrent;
        float y = ui.mouseY() - queueList.screenY();
        return x >= iconX - 2f && x <= iconX + QUEUE_CLOSE_SIZE + 2f
                && y >= iconY - 2f && y <= iconY + QUEUE_CLOSE_SIZE + 2f;
    }

    /** 打开/关闭播放队列页。 */
    public static void toggleQueue() {
        if (QUEUE_OPEN.peek()) {
            closeQueue();
        } else {
            openQueue();
        }
    }

    /** 打开队列页：从主界面右边缘向左滑入。 */
    public static void openQueue() {
        if (QUEUE_OPEN.peek() && !queueClosing) {
            return;
        }
        if (MESSAGE_OPEN.peek()) {
            dismissMessagesImmediately();
        }
        ensureQueueList();
        refreshQueueList();
        if (queueList != null) {
            // 只把列表滚动到当前播放歌曲所在行（显示为该行在最上方），不改变队列顺序。
            int current = MusicLibrary.get().controller().currentIndex();
            queueList.scrollTo(current < 0 ? 0f : current * queueList.rowHeight(), false);
        }
        UiElement panel = find("queue-panel");
        if (panel == null) {
            return;
        }
        queueClosing = false;
        queueSlideAnimating = false;
        queueSlideWaiting = true;
        queueSlideCurrent = 0f;
        queueSlideDistance = 0f;
        // 先保持透明停在原位，等下一帧拿到面板宽度后再从右侧开始滑动，避免首帧闪现。
        panel.setStyle(panel.inlineStyle().toBuilder()
                .set(Styles.OPACITY, 0f)
                .set(Styles.TRANSLATE_X, 0f)
                .build());
        QUEUE_OPEN.set(true);
    }

    /** 关闭队列页：向右滑出面板区域，滑到底后再隐藏。 */
    public static void closeQueue() {
        if (!QUEUE_OPEN.peek() || queueClosing) {
            return;
        }
        UiElement panel = find("queue-panel");
        if (panel == null || queueSlideWaiting) {
            queueSlideWaiting = false;
            queueSlideAnimating = false;
            QUEUE_OPEN.set(false);
            return;
        }
        if (queueSlideDistance <= 0f) {
            queueSlideDistance = panel.width();
        }
        if (queueSlideDistance <= 0f) {
            queueSlideAnimating = false;
            QUEUE_OPEN.set(false);
            return;
        }
        queueClosing = true;
        queueSlideFrom = queueSlideCurrent;
        queueSlideTo = queueSlideDistance;
        queueSlideStart = System.currentTimeMillis();
        queueSlideAnimating = true;
    }

    /** 每帧推进队列页的水平滑动；关闭滑到底后隐藏。 */
    private static void tickQueueSlide() {
        if (!QUEUE_OPEN.peek()) {
            return;
        }
        UiElement panel = find("queue-panel");
        if (panel == null) {
            return;
        }
        if (queueSlideWaiting) {
            if (panel.width() <= 0f) {
                return;
            }
            queueSlideWaiting = false;
            queueSlideDistance = panel.width();
            queueSlideCurrent = queueSlideDistance;
            queueSlideFrom = queueSlideDistance;
            queueSlideTo = 0f;
            queueSlideStart = System.currentTimeMillis();
            queueSlideAnimating = true;
            queueClosing = false;
            applyQueueSlide(panel, queueSlideCurrent, 1f);
            return;
        }
        if (!queueSlideAnimating) {
            return;
        }
        float t = Math.min(1f, (System.currentTimeMillis() - queueSlideStart) / (float) QUEUE_SLIDE_MS);
        float eased = 1f - (1f - t) * (1f - t);
        queueSlideCurrent = queueSlideFrom + (queueSlideTo - queueSlideFrom) * eased;
        applyQueueSlide(panel, queueSlideCurrent, 1f);
        if (t >= 1f) {
            queueSlideAnimating = false;
            if (queueClosing) {
                queueClosing = false;
                QUEUE_OPEN.set(false);
            }
        }
    }

    private static void applyQueueSlide(UiElement panel, float translateX, float opacity) {
        panel.setStyle(panel.inlineStyle().toBuilder()
                .set(Styles.TRANSLATE_X, translateX)
                .set(Styles.OPACITY, opacity)
                .build());
    }

    public static void toggleMessages() {
        if (MESSAGE_OPEN.peek()) {
            closeMessages();
        } else {
            openMessages();
        }
    }

    public static void openMessages() {
        if (MESSAGE_OPEN.peek() && !messageClosing) {
            return;
        }
        if (QUEUE_OPEN.peek()) {
            dismissQueueImmediately();
        }
        ensureMessageList();
        refreshMessageList();
        MessageCenter.markRead();
        UiElement panel = find("message-panel");
        if (panel == null) {
            return;
        }
        messageClosing = false;
        messageSlideAnimating = false;
        messageSlideWaiting = true;
        messageSlideCurrent = 0f;
        messageSlideDistance = 0f;
        // 等布局拿到面板宽度后，从 rail 右侧向左到右滑入。
        panel.setStyle(panel.inlineStyle().toBuilder()
                .set(Styles.OPACITY, 0f)
                .set(Styles.TRANSLATE_X, 0f)
                .build());
        MESSAGE_OPEN.set(true);
    }

    /** 关闭消息页：向左滑出 rail 右侧的区域，滑到底后再隐藏。 */
    public static void closeMessages() {
        if (!MESSAGE_OPEN.peek() || messageClosing) {
            return;
        }
        UiElement panel = find("message-panel");
        if (panel == null || messageSlideWaiting) {
            messageSlideWaiting = false;
            messageSlideAnimating = false;
            MESSAGE_OPEN.set(false);
            return;
        }
        if (messageSlideDistance <= 0f) {
            messageSlideDistance = panel.width();
        }
        if (messageSlideDistance <= 0f) {
            messageSlideAnimating = false;
            MESSAGE_OPEN.set(false);
            return;
        }
        messageClosing = true;
        messageSlideFrom = messageSlideCurrent;
        messageSlideTo = -messageSlideDistance;
        messageSlideStart = System.currentTimeMillis();
        messageSlideAnimating = true;
    }

    public static void clearMessages() {
        MessageCenter.clear();
        refreshMessageList();
    }

    private static void tickMessageSlide() {
        if (!MESSAGE_OPEN.peek()) {
            return;
        }
        UiElement panel = find("message-panel");
        if (panel == null) {
            return;
        }
        if (messageSlideWaiting) {
            if (panel.width() <= 0f) {
                return;
            }
            messageSlideWaiting = false;
            messageSlideDistance = panel.width();
            messageSlideCurrent = -messageSlideDistance;
            messageSlideFrom = messageSlideCurrent;
            messageSlideTo = 0f;
            messageSlideStart = System.currentTimeMillis();
            messageSlideAnimating = true;
            messageClosing = false;
            applyMessageSlide(panel, messageSlideCurrent);
            return;
        }
        if (!messageSlideAnimating) {
            return;
        }
        float t = Math.min(1f,
                (System.currentTimeMillis() - messageSlideStart) / (float) MESSAGE_SLIDE_MS);
        float eased = 1f - (1f - t) * (1f - t);
        messageSlideCurrent = messageSlideFrom + (messageSlideTo - messageSlideFrom) * eased;
        applyMessageSlide(panel, messageSlideCurrent);
        if (t >= 1f) {
            messageSlideAnimating = false;
            if (messageClosing) {
                messageClosing = false;
                MESSAGE_OPEN.set(false);
            }
        }
    }

    private static void applyMessageSlide(UiElement panel, float translateX) {
        panel.setStyle(panel.inlineStyle().toBuilder()
                .set(Styles.TRANSLATE_X, translateX)
                .set(Styles.OPACITY, 1f)
                .build());
    }

    private static void dismissMessagesImmediately() {
        MESSAGE_OPEN.set(false);
        messageClosing = false;
        messageSlideWaiting = false;
        messageSlideAnimating = false;
        messageSlideCurrent = 0f;
        messageSlideDistance = 0f;
    }

    private static void dismissQueueImmediately() {
        QUEUE_OPEN.set(false);
        queueClosing = false;
        queueSlideWaiting = false;
        queueSlideAnimating = false;
        queueSlideCurrent = 0f;
        queueSlideDistance = 0f;
    }

    private static void ensureLists() {
        ensureNowLoadingSpinner();
        ensureSeekBar();
        ensureQueueList();
        UiElement songHost = find("song-list-host");
        if (songHost != null && songList == null) {
            songList = new VirtualList<>(SONG_ROW_HEIGHT, PlayerWindow::paintSongRow);
            songList.width(Dim.FILL);
            songList.height(Dim.FILL);
            songList.grow(1f);
            songList.zebra(false);
            songList.onActivate(PlayerWindow::playSong);
            songList.activateOnClick(true);
            songList.rowChrome(false);
        songList.emptyText("这里还没有歌曲");
            songList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                    .set(Styles.BORDER_WIDTH, 0f));
            songList.items(SONGS);
            songHost.addChild(songList);

            songHighlight = new PlaylistSelectionHighlight(songList);
            songHighlight.absolute(0f, 0f);
            songHighlight.width(Dim.FILL);
            songHighlight.height(Dim.FILL);
            songHighlight.index(-1);
            // 放在列表下方，避免高亮条遮住封面和标题。
            songHost.addChild(0, songHighlight);
        }
        UiElement playlistHost = find("playlist-list-host");
        if (playlistHost != null && playlistList == null) {
            playlistList = new VirtualList<>(PLAYLIST_ROW_HEIGHT, PlayerWindow::paintPlaylistRow);
            playlistList.width(Dim.FILL);
            playlistList.height(Dim.FILL);
            playlistList.grow(1f);
            playlistList.zebra(false);
            playlistList.onActivate(PlayerWindow::selectPlaylist);
            playlistList.activateOnClick(true);
            playlistList.rowChrome(false);
        playlistList.emptyText("暂无歌单");
            playlistList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                    .set(Styles.BORDER_WIDTH, 0f));
            playlistList.items(PLAYLISTS);
            playlistList.select(selectedIndex);
            playlistHost.addChild(playlistList);

            playlistHighlight = new PlaylistSelectionHighlight(playlistList);
            playlistHighlight.absolute(0f, 0f);
            playlistHighlight.width(Dim.FILL);
            playlistHighlight.height(Dim.FILL);
            playlistHighlight.index(selectedIndex);
            // 放在列表下方：磨砂高亮条不能遮住行内容。
            playlistHost.addChild(0, playlistHighlight);
        }
    }

    private static void playSong(SongInfo song) {
        int index = SONGS.indexOf(song);
        if (index < 0) {
            restoreSongSelection();
            return;
        }
        if (clickedLike(song, songList, index)) {
            toggleLike(song);
            restoreSongSelection();
            return;
        }
        if (clickedMore(song, songList, index)) {
            var ui = uiRoot();
            if (ui != null) {
                openSongMenu(ui.mouseX(), ui.mouseY(), song, currentPlaylist());
            }
            restoreSongSelection();
            return;
        }
        Boolean playable = com.nana.musicplayer.music.PlayableCache.get(song.mid());
        if (Boolean.FALSE.equals(playable)) {
            Toast.show("这首歌暂时无法播放");
            restoreSongSelection();
            return;
        }
        if (song.vipOnly() && !loggedIn()) {
            Toast.show("需要VIP哦");
            restoreSongSelection();
            return;
        }
        if (MusicRoomPanel.isMember() && !MusicRoomPanel.isMyRoomHost() && !queueIsRoom) {
            Toast.show("房间内请使用房间歌曲列表播放");
            restoreSongSelection();
            return;
        }
        if (MusicRoomPanel.isMember() && !MusicRoomPanel.can(
                com.nana.musicplayer.network.Payloads.PlaybackAction.PLAY)) {
            Toast.show("你没有播放的权限");
            restoreSongSelection();
            return;
        }
        var controller = MusicLibrary.get().controller();
        if (queueIsRoom) {
            if (MusicRoomPanel.isMember() && !MusicRoomPanel.isMyRoomHost()) {
                // 队员点歌只是单曲播放，不改变自己的房间队列位置；播完由房主侧恢复原队列。
                controller.playSingle(song);
                return;
            }
            // 房间歌曲视图优先：整张房间列表作为播放队列。
            // 之前放在「最近播放」判断之后，未登录时当前歌单常是最近播放，会被它抢先走单曲播放。
            controller.setQueue("__room__", "房间歌曲", MusicRoomPanel.roomSongs());
            controller.playAt(index);
            return;
        }
        if (RecentSongs.PLAYLIST_ID.equals(currentPlaylistId())) {
            // 每次点击最近播放都以最新的 RecentSongs 列表整体重建队列：
            // 播放歌曲会更新最近列表顺序，重新点击时队列必须反映更新后的顺序。
            List<SongInfo> recent = RecentSongs.songs();
            int recentIndex = -1;
            for (int i = 0; i < recent.size(); i++) {
                SongInfo candidate = recent.get(i);
                if (candidate != null && candidate.mid().equals(song.mid())) {
                    recentIndex = i;
                    break;
                }
            }
            if (recentIndex >= 0) {
                controller.setQueue(RecentSongs.PLAYLIST_ID, RecentSongs.PLAYLIST_NAME, recent);
                controller.playAt(recentIndex);
                return;
            }
            // 罕见情况下界面快照与最近播放存储不同步：仍按当前可见列表播放，避免点击无反应。
            controller.setQueue(RecentSongs.PLAYLIST_ID, RecentSongs.PLAYLIST_NAME, SONGS);
            controller.playAt(index);
            return;
        }
        PlaylistInfo sourcePlaylist = currentPlaylist();
        String sourceName = sourcePlaylist == null ? currentPlaylistId() : sourcePlaylist.name();
        controller.setQueue(currentPlaylistId(), sourceName, SONGS);
        controller.playAt(index);
    }

    // ---------------------------------------------------------------- 行绘制

    static final int TEXT_COLOR = 0xFF1A1A1A;
    /** 队列页里当前正在播放歌曲的文字绿色（与歌词按钮激活色一致）。 */
    private static final int QUEUE_PLAYING_COLOR = 0xFF53E17C;
    /** 歌曲列表和正在播放队列共用的 VIP 标签文字颜色。 */
    private static final int VIP_BADGE_COLOR = 0xFFE6A23C;
    static final int MUTED_COLOR = 0xFF7A7A7A;
    static final int ROW_HOVER = 0x0A000000;
    /** 歌曲行的“更多”图标（取代旧的时长文本）。 */
    private static final String MORE_ICON =
            "nanamusicplayer:textures/gui/icons/more.png";
    /** 本地已缓存标记：画在歌手名后面的小勾。 */
    private static final String CHECK_ICON =
            "nanamusicplayer:textures/gui/icons/check.png";

    /** 未收藏状态下使用的空心爱心图标。 */
    private static final String HEART_OUTLINE =
            "nanamusicplayer:textures/gui/icons/heart-outline.png";
    static final float ROW_FONT = 0.75f;

    static void paintSongRow(Canvas canvas, SongInfo song, int index, float x, float y,
                                     float w, float h, VirtualList.RowState row) {
        if (flashMid != null && flashMid.equals(song.mid())) {
            long now = System.currentTimeMillis();
            if (now < flashUntil) {
                float left = 1f - (now - (flashUntil - FLASH_DURATION)) / (float) FLASH_DURATION;
                int alpha = Math.round(0x99 * Math.max(0f, Math.min(1f, left)));
                canvas.fillRoundRect(x, y, w, h, Radii.all(5f),
                        Brush.solid(Color.withAlpha(accentColor(), alpha)));
            }
        }
        boolean playing = song.mid().equals(playingMid());
        if (playing) {
            // 磨砂高亮条由 songHighlight 绘制（它在行之间滑动）。
        } else if (row.selected()) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(5f),
                    Brush.solid(Color.withAlpha(accentColor(), 0x29)));
        } else if (row.hovered()) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(5f), Brush.solid(ROW_HOVER));
        }

        float cover = 20f;
        float coverX = x + 9f;
        float coverY = y + (h - cover) / 2f;
        drawCover(canvas, song.coverUrl(), coverX, coverY, cover);
        TextMetrics metrics = canvas.textMetrics();
        float textX = coverX + cover + 4f;
        String badge = null;
        int badgeColor = MUTED_COLOR;
        if (song.vipOnly()) {
            badge = "VIP";
            badgeColor = VIP_BADGE_COLOR;
        }
        Boolean playable = com.nana.musicplayer.music.PlayableCache.get(song.mid());
        if (playable != null && !playable) {
            badge = "无版权";
            badgeColor = 0xFFE06767;
        }
        float badgeScale = ROW_FONT * 0.85f;
        float badgeWidth = badge == null ? 0f : metrics.width(badge) * badgeScale + 5f;
        float moreSize = 10f;
        float moreGap = 6f;
        float moreRight = x + w - 8f;
        float moreLeft = moreRight - moreSize;
        float likeSize = 10f;
        float likeGap = 6f;
        float likeRight = moreLeft - likeGap;
        float likeLeft = likeRight - likeSize;
        float timeWidth = moreSize + moreGap;
        float maxWidth = Math.max(20f,
                x + w - 8f - timeWidth - badgeWidth - 6f - likeSize - likeGap - textX) / ROW_FONT;
        float line = metrics.lineHeight() * ROW_FONT;
        float top = y + (h - (line * 2f + 2f)) / 2f;
        String title = fit(metrics, song.title(), maxWidth);
        canvas.save();
        canvas.translate(textX, top);
        canvas.scale(ROW_FONT, ROW_FONT);
        canvas.drawText(title, 0f, 0f, TEXT_COLOR, false);
        canvas.restore();
        if (badge != null) {
            // 标签紧贴标题；标题被截断时紧跟在省略号之后。
            float titleWidth = Math.min(metrics.width(title) * ROW_FONT, maxWidth * ROW_FONT);
            float badgeX = textX + titleWidth + 4f;
            float badgeText = metrics.width(badge) * badgeScale;
            float badgeLine = metrics.lineHeight() * badgeScale;
            canvas.fillRoundRect(badgeX - 2f, top - 1f, badgeText + 4f, badgeLine + 2f,
                    Radii.all(2f), Brush.solid(0x20000000));
            canvas.save();
            canvas.translate(badgeX, top);
            canvas.scale(badgeScale, badgeScale);
            canvas.drawText(badge, 0f, 0f, badgeColor, false);
            canvas.restore();
        }
        // 本地缓存检查：命中时在歌手名后追加一个小勾（5px、50% 透明度）。
        boolean cachedSong = com.nana.musicplayer.music.SongCacheIndex.cachedMids()
                .contains(song.mid());
        float checkSize = 5f;
        float checkGap = 2f;
        float artistMaxWidth = cachedSong
                ? Math.max(10f, maxWidth - (checkSize + checkGap) / ROW_FONT)
                : maxWidth;
        String artistText = fit(metrics, song.artist(), artistMaxWidth);
        canvas.save();
        canvas.translate(textX, top + line + 2f);
        canvas.scale(ROW_FONT, ROW_FONT);
        canvas.drawText(artistText, 0f, 0f, MUTED_COLOR, false);
        canvas.restore();
        if (cachedSong) {
            float artistWidth = metrics.width(artistText) * ROW_FONT;
            float checkX = textX + artistWidth + checkGap;
            float checkY = top + line + 2f
                    + (metrics.lineHeight() * ROW_FONT - checkSize) / 2f;
            canvas.drawTexture(IconTextures.ref(CHECK_ICON), checkX, checkY, checkSize, checkSize, 0x80FFFFFF);
        }
        float moreX = x + moreLeft;
        float moreY = y + (h - moreSize) / 2f;
        // 屏幕坐标命中检测在 tickMoreHover() 中执行；这里的绘制坐标是列表局部坐标。
        HoverFade moreFade = MORE_HOVER.get(song.mid());
        float fade = moreFade == null ? 0f : Math.max(0f, Math.min(1f, moreFade.value));
        if (fade > 0.01f) {
            // 紧贴图标的小胶囊底色（1px 内边距），透明度跟随淡入淡出值。
            int alpha = Math.round(0x14 * fade);
            canvas.fillRoundRect(moreX - 1f, moreY - 1f, moreSize + 2f, moreSize + 2f,
                    Radii.all(3f), Brush.solid(alpha << 24));
        }
        canvas.drawTexture(IconTextures.ref(MORE_ICON), moreX, moreY, moreSize, moreSize,
                lerpRgb(0xFF8A8F98, 0xFF2A2321, fade));
        // 只有登录状态才显示收藏状态：未登录时不回放上次登录留下的红心。
        boolean likedSong = loggedIn() && MusicLibrary.get().likedMids().contains(song.mid());
        float heartScale = likeBounce(song.mid(), likedSong);
        heartScale *= likeHoverScale(song.mid());   // 弹性动画的悬停放大
        drawHeart(canvas, x + likeLeft, y + (h - likeSize) / 2f, likeSize,
                likedSong, heartScale);
    }

    /** 爱心收藏的绘制：已收藏为实心，未收藏为空心。 */
    private static void drawHeart(Canvas canvas, float x, float y, float size,
                                  boolean filled, float bounce) {
        float s = size * bounce;
        float offset = (size - s) / 2f;
        float c = s / 2f;
        if (!filled) {
            // 白色 tint 表示使用纹理自身的颜色，不做重新着色。
            canvas.drawTexture(IconTextures.ref(HEART_OUTLINE), x + offset, y + offset, s, s, 0xFFFFFFFF);
            return;
        }
        int color = 0xFFFF6B8A;
        Brush brush = Brush.solid(color);
        float r = 0.22f * s;
        canvas.save();
        canvas.translate(x + offset, y + offset);
        canvas.fillCircle(c + (0.30f - 0.5f) * s, c + (0.38f - 0.5f) * s, r, brush);
        canvas.fillCircle(c + (0.70f - 0.5f) * s, c + (0.38f - 0.5f) * s, r, brush);
        canvas.fillQuad(
                c + (0.147f - 0.5f) * s, c + (0.538f - 0.5f) * s,
                c, c + (0.40f - 0.5f) * s,
                c + (0.853f - 0.5f) * s, c + (0.538f - 0.5f) * s,
                c, c + (0.88f - 0.5f) * s,
                color, color, color, color);
        canvas.restore();
    }

    /** RGB 线性插值（保留 alpha）。 */
    private static int lerpRgb(int from, int to, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int r = (int) (((from >> 16) & 0xFF) + ((((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * k));
        int g = (int) (((from >> 8) & 0xFF) + ((((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * k));
        int b = (int) ((from & 0xFF) + (((to & 0xFF) - (from & 0xFF)) * k));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** 切换收藏后的短动画：收藏时弹出放大，取消收藏时缩小。 */
    private static float likeBounce(String mid, boolean liked) {
        Long start = LIKE_ANIM.get(mid);
        if (start == null) {
            return 1f;
        }
        float t = (System.currentTimeMillis() - start) / 260f;
        if (t >= 1f) {
            LIKE_ANIM.remove(mid);
            return 1f;
        }
        float amplitude = liked ? 0.35f : -0.25f;
        return 1f + amplitude * (float) Math.sin(t * Math.PI);
    }

    /** 重新计算鼠标位于哪一行的图标上（三个列表：歌单、发现、搜索）。 */
    private static void tickMoreHover() {
        moreHoverMid = null;
        likeHoverMid = null;
        hoverList(songList, SONGS);
        hoverList(discoverList, DISCOVER_SONGS);
        hoverList(SearchPanel.listForHover(), SearchPanel.resultsForHover());
        tickLikeHover();
    }

    /** 把所有爱心缓动回 1.0，并把悬停的那一个放大到 1.2。 */
    private static void tickLikeHover() {
        for (var anim : LIKE_HOVER.values()) {
            anim.target = 1f;
        }
        if (likeHoverMid != null) {
            LIKE_HOVER.computeIfAbsent(likeHoverMid, mid -> new HoverScale()).target = 1.2f;
        }
        for (var anim : LIKE_HOVER.values()) {
            anim.value += (anim.target - anim.value) * 0.25f;
        }
        // “更多”图标背景：悬停时淡入，离开时淡出。
        for (var fade : MORE_HOVER.values()) {
            fade.target = 0f;
        }
        if (moreHoverMid != null) {
            MORE_HOVER.computeIfAbsent(moreHoverMid, mid -> new HoverFade()).target = 1f;
        }
        for (var fade : MORE_HOVER.values()) {
            fade.value += (fade.target - fade.value) * 0.3f;
        }
        MORE_HOVER.entrySet().removeIf(entry ->
                !entry.getKey().equals(moreHoverMid) && entry.getValue().value < 0.01f);
        if (LIKE_HOVER.size() > 64) {
            LIKE_HOVER.entrySet().removeIf(entry ->
                    !entry.getKey().equals(likeHoverMid) && Math.abs(entry.getValue().value - 1f) < 0.01f);
        }
    }

    private static float likeHoverScale(String mid) {
        HoverScale anim = LIKE_HOVER.get(mid);
        return anim == null ? 1f : anim.value;
    }

    private static void hoverList(VirtualList<SongInfo> list, List<SongInfo> songs) {
        if (list == null || songs == null || songs.isEmpty()) {
            return;
        }
        // 只对指针真正悬停的列表生效。搜索页把主列表 / 发现列表隐藏（if="!searchMode"），
        // 但它们的坐标还在；若继续参与命中，会把「更多 / 爱心」高亮算到主列表那一行的歌上，
        // 于是搜索列表里同名的行（或别的行）出现高亮 —— 看起来就是「高亮在错误的行」。
        var root = uiRoot();
        if (root == null) {
            return;
        }
        boolean inside = false;
        for (UiElement e = root.hovered(); e != null; e = e.parent()) {
            if (e == list) {
                inside = true;
                break;
            }
        }
        if (!inside) {
            return;
        }
        if (moreHoverMid == null) {
            moreHoverMid = hoveredMoreMid(list, songs);
        }
        if (likeHoverMid == null) {
            likeHoverMid = hoveredLikeMid(list, songs);
        }
    }

    private static String hoveredLikeMid(VirtualList<SongInfo> list, List<SongInfo> songs) {
        var ui = uiRoot();
        if (ui == null || list == null || songs.isEmpty()) {
            return null;
        }
        float rowHeight = list.rowHeight();
        float y = ui.mouseY() - list.screenY() - list.padding().top() + list.scrollOffset();
        int index = (int) Math.floor(y / rowHeight);
        if (index < 0 || index >= songs.size()) {
            return null;
        }
        SongInfo song = songs.get(index);
        return clickedLike(song, list, index) ? song.mid() : null;
    }

    private static String hoveredMoreMid(VirtualList<SongInfo> list, List<SongInfo> songs) {
        var ui = uiRoot();
        if (ui == null || list == null || songs.isEmpty()) {
            return null;
        }
        float rowHeight = list.rowHeight();
        float y = ui.mouseY() - list.screenY() - list.padding().top() + list.scrollOffset();
        int index = (int) Math.floor(y / rowHeight);
        if (index < 0 || index >= songs.size()) {
            return null;
        }
        SongInfo song = songs.get(index);
        return clickedMore(song, list, index) ? song.mid() : null;
    }

    /** 点击落在该行的“更多”图标上时为 true。 */
    static boolean clickedMore(SongInfo song, VirtualList<SongInfo> list, int index) {
        var root = uiRoot();
        if (root == null || list == null || index < 0) {
            return false;
        }
        float rowHeight = list.rowHeight();
        float rowY = list.screenY() + list.padding().top() + index * rowHeight
                - list.scrollOffset();
        float mouseY = root.mouseY();
        if (mouseY < rowY || mouseY > rowY + rowHeight) {
            return false;
        }
        float rowW = list.width() - list.padding().horizontal() - 6f;
        float rowX = list.screenX() + list.padding().left();
        float moreRight = rowX + rowW - 8f;
        float moreLeft = moreRight - 10f;
        float mouseX = root.mouseX();
        return mouseX >= moreLeft - 3f && mouseX <= moreRight + 3f;
    }

    /** 点击落在 {@code list} 中 {@code song} 的爱心图标上时为 true。 */
    static boolean clickedLike(SongInfo song, VirtualList<SongInfo> list, int index) {
        var root = uiRoot();
        if (root == null || list == null || index < 0) {
            return false;
        }
        float rowHeight = list.rowHeight();
        float rowY = list.screenY() + list.padding().top() + index * rowHeight
                - list.scrollOffset();
        float mouseX = root.mouseX();
        float mouseY = root.mouseY();
        if (mouseY < rowY || mouseY > rowY + rowHeight) {
            return false;
        }
        // 列表现在始终为滚动条预留空间。
        float rowW = list.width() - list.padding().horizontal() - 6f;
        float rowX = list.screenX() + list.padding().left();
        float moreLeft = rowX + rowW - 8f - 10f;
        float likeRight = moreLeft - 6f;
        float likeLeft = likeRight - 10f;
        return mouseX >= likeLeft - 3f && mouseX <= likeRight + 3f;
    }

    /** 把歌曲加入或移出“喜欢”列表（在后台调用服务端接口）。 */
    static void toggleLike(SongInfo song) {
        if (!loggedIn()) {
            Toast.show("请登录后再收藏哦");
            return;
        }
        MusicLibrary library = MusicLibrary.get();
        boolean liked = library.likedMids().contains(song.mid());
        LIKE_ANIM.put(song.mid(), System.currentTimeMillis());
        if (liked) {
            library.removeLikedSongLocal(song.mid());
            library.source().unlikeSong(song.mid());
            Toast.show("已取消喜欢");
        } else {
            library.addLikedSongLocal(song);
            library.source().likeSong(song.mid());
            Toast.show("已添加到我喜欢");
        }
        if (songList != null) {
            songList.refresh();
        }
        if (discoverList != null) {
            discoverList.refresh();
        }
        updatePlaylistRow(MusicLibrary.LIKE_PLAYLIST_ID, library.likeCachedSongs());
    }

    static void paintPlaylistRow(Canvas canvas, PlaylistInfo playlist, int index, float x, float y,
                                         float w, float h, VirtualList.RowState row) {
        // 搜索列表首行的空占位：可滚动，但不绘制。
        if (playlist == null || playlist.id().isEmpty()) {
            return;
        }
        boolean selected = row.selected();
        if (!selected && row.hovered()) {
            // 选中行由 PlaylistSelectionHighlight 绘制（它在行之间滑动）。
            canvas.fillRoundRect(x, y, w, h, Radii.all(6f), Brush.solid(ROW_HOVER));
        }

        float cover = 24f;
        float coverX = x + 9f;
        float coverY = y + (h - cover) / 2f;
        drawCover(canvas, playlist.coverUrl(), coverX, coverY, cover);
        TextMetrics metrics = canvas.textMetrics();
        float textX = coverX + cover + 5f;
        String count = playlist.songCount() > 0 ? String.valueOf(playlist.songCount()) + " 首" : "";
        float maxWidth = Math.max(20f, x + w - 8f - textX) / ROW_FONT;
        float line = metrics.lineHeight() * ROW_FONT;
        float small = ROW_FONT;
        float block = count.isEmpty() ? line : line + 1f + metrics.lineHeight() * small;
        float top = y + (h - block) / 2f;
        canvas.save();
        canvas.translate(textX, top);
        canvas.scale(ROW_FONT, ROW_FONT);
        canvas.drawText(fit(metrics, playlist.name(), maxWidth), 0f, 0f, TEXT_COLOR, false);
        canvas.restore();
        if (!count.isEmpty()) {
            canvas.save();
            canvas.translate(textX, top + line + 1f);
            canvas.scale(small, small);
            canvas.drawText(count, 0f, 0f, MUTED_COLOR, false);
            canvas.restore();
        }
    }

    static String fit(TextMetrics metrics, String text, float width) {
        if (text == null) {
            return "";
        }
        if (metrics.width(text) <= width) {
            return text;
        }
        String dots = "…";
        int n = text.length();
        while (n > 0 && metrics.width(text.substring(0, n)) + metrics.width(dots) > width) {
            n--;
        }
        return text.substring(0, n) + dots;
    }

    static void drawCover(Canvas canvas, String url, float x, float y, float size) {
        TextureRef cover = url != null && !url.isEmpty() ? CoverLoader.rawTexture(url) : null;
        if (cover != null) {
            canvas.drawTextureRoundedAA(cover,
                    x, y, size, size, 0f, 0f, 1f, 1f, Radii.all(size * COVER_CORNER), Color.WHITE);
        } else if (url != null && !url.isEmpty()) {
            requestCover(url);
            canvas.fillRoundRect(x, y, size, size, Radii.all(4f), Brush.solid(0x1A000000));
        }
    }

    static void requestCover(String url) {
        if (url == null || url.isEmpty() || CoverLoader.rawTexture(url) != null) {
            return;
        }
        if (COVERS_IN_FLIGHT.contains(url) || COVERS_IN_FLIGHT.size() >= MAX_CONCURRENT_COVERS) {
            return;
        }
        COVERS_IN_FLIGHT.add(url);
        CoverLoader.loadRaw(url, COVER_CORNER, texture -> {
            COVERS_IN_FLIGHT.remove(url);
            if (songList != null) {
                songList.refresh();
            }
            if (playlistList != null) {
                playlistList.refresh();
            }
        });
    }

    /** 把数据重新应用到两个列表（开销很小：行按需绘制）。 */
    private static void refreshLists() {
        // 房间歌曲视图期间标题固定为「房间歌曲」，否则切歌时这里会把标题改回左侧歌单名。
        if (isRoomSongsShown()) {
            setText("songs-title-label", "房间歌曲");
        } else {
            setText("songs-title-label", PLAYLISTS.isEmpty() || selectedIndex >= PLAYLISTS.size()
                    ? "歌单" : PLAYLISTS.get(selectedIndex).name());
        }
        if (playlistList != null) {
            playlistList.items(PLAYLISTS);
            playlistList.select(selectedIndex);
            playlistList.refresh();
        }
        if (songList != null) {
            songList.items(SONGS);
            songList.refresh();
        }
    }

    // ---------------------------------------------------------------- 歌单

    private static void loadPlaylists() {
        MusicLibrary library = MusicLibrary.get();
        // 后台刷新（TTL）通过此监听器发布结果。
        library.setPlaylistsListener(fresh -> Minecraft.getInstance().execute(() -> {
            applyPlaylists(fresh, false);
            fetchEnabledRecommendPlaylists();
        }));
        library.playlists().whenComplete((playlists, error) -> Minecraft.getInstance().execute(() -> {
            if (error != null) {
                NanaMusicPlayer.LOGGER.error("[music] failed to load playlists", error);
                subtitle = "歌单加载失败";
                refreshLists();
                return;
            }
            applyPlaylists(playlists, true);
            fetchEnabledRecommendPlaylists();
        }));
    }

    /** 设置开关变化：立即重建歌单显示；开启时同时拉取对应歌单。 */
    private static void onRecommendPlaylistSettingChanged(boolean million, boolean enabled) {
        if (!loggedIn()) {
            return;
        }
        String previousId = currentPlaylistId();
        applyPlaylists(lastPlaylists, false);
        if (!java.util.Objects.equals(previousId, currentPlaylistId())) {
            // 关闭的推荐歌单原先处于选中状态时，applyPlaylists 会回退到其他行；
            // 这里补上回退行的歌曲加载，避免右侧仍停留在被隐藏的歌曲列表。
            loadSongs(selectedIndex, true);
        }
        if (enabled) {
            fetchRecommendPlaylist(million);
        }
    }

    /** 在拉取账号歌单后，按开关状态拉取启用的推荐歌单。 */
    private static void fetchEnabledRecommendPlaylists() {
        if (!loggedIn()) {
            return;
        }
        if (com.nana.musicplayer.config.MusicPlayerConfig.millionPlaylistEnabled()) {
            fetchRecommendPlaylist(true);
        }
        if (com.nana.musicplayer.config.MusicPlayerConfig.daily30PlaylistEnabled()) {
            fetchRecommendPlaylist(false);
        }
    }

    private static void fetchRecommendPlaylist(boolean million) {
        if (!loggedIn()) {
            return;
        }
        MusicLibrary library = MusicLibrary.get();
        CompletableFuture<List<SongInfo>> future = million
                ? library.millionSongs()
                : library.daily30Songs();
        future.whenComplete((songs, error) -> Minecraft.getInstance().execute(() -> {
            boolean enabled = million
                    ? com.nana.musicplayer.config.MusicPlayerConfig.millionPlaylistEnabled()
                    : com.nana.musicplayer.config.MusicPlayerConfig.daily30PlaylistEnabled();
            if (error == null && enabled && loggedIn()) {
                applyPlaylists(lastPlaylists, false);
            }
        }));
    }

    /** 构建显示用歌单列表（内置歌单在前）并应用，同时保留当前选择。 */
    private static void applyPlaylists(List<PlaylistInfo> playlists, boolean initial) {
        MusicLibrary library = MusicLibrary.get();
        lastPlaylists = playlists == null ? List.of() : playlists;
        List<PlaylistInfo> valid = playlists == null ? List.of()
                : playlists.stream()
                        .filter(p -> p.name() != null && !p.name().isBlank())
                        .toList();
        List<SongInfo> recent = RecentSongs.songs();
        String recentCover = recent.isEmpty() ? "" : recent.get(0).coverUrl();

        List<PlaylistInfo> display = new ArrayList<>();
        boolean loggedIn = loggedIn();
        if (loggedIn) {
            List<SongInfo> liked = library.likeCachedSongs();
            if (liked != null && !liked.isEmpty()) {
                lastLikedSongs = liked;
            } else if (!lastLikedSongs.isEmpty()) {
                liked = lastLikedSongs;   // 保留该行，避免先闪一下空列表
            }
            if ((liked == null || liked.isEmpty()) && initial && !likeWaitPending) {
                // 首次构建：等待“喜欢”缓存，避免先画出一个空行。
                likeWaitPending = true;
                library.likeSongs().thenAccept(list -> Minecraft.getInstance().execute(() -> {
                    likeWaitPending = false;
                    applyPlaylists(lastPlaylists, true);
                }));
                return;
            }
            int likedCount = liked == null ? 0 : liked.size();
            String likedCover = liked == null || liked.isEmpty() ? "" : liked.get(0).coverUrl();
            display.add(new PlaylistInfo(MusicLibrary.LIKE_PLAYLIST_ID,
                    MusicLibrary.LIKE_PLAYLIST_NAME, "", likedCount, likedCover));

            if (com.nana.musicplayer.config.MusicPlayerConfig.millionPlaylistEnabled()) {
                List<SongInfo> million = library.millionCachedSongs();
                int millionCount = million == null ? 0 : million.size();
                String millionCover = million == null || million.isEmpty() ? "" : million.get(0).coverUrl();
                display.add(new PlaylistInfo(MusicLibrary.MILLION_PLAYLIST_ID,
                        MusicLibrary.MILLION_PLAYLIST_NAME, "", millionCount, millionCover));
            }

            if (com.nana.musicplayer.config.MusicPlayerConfig.daily30PlaylistEnabled()) {
                List<SongInfo> daily = library.daily30CachedSongs();
                int dailyCount = daily == null ? 0 : daily.size();
                String dailyCover = daily == null || daily.isEmpty() ? "" : daily.get(0).coverUrl();
                display.add(new PlaylistInfo(MusicLibrary.DAILY30_PLAYLIST_ID,
                        MusicLibrary.DAILY30_PLAYLIST_NAME, "", dailyCount, dailyCover));
            }
        }
        display.add(new PlaylistInfo(RecentSongs.PLAYLIST_ID, RecentSongs.PLAYLIST_NAME,
                "", recent.size(), recentCover));
        if (loggedIn) {
            for (PlaylistInfo playlist : valid) {
                if (MusicLibrary.LIKE_PLAYLIST_ID.equals(playlist.id())
                        || MusicLibrary.MILLION_PLAYLIST_ID.equals(playlist.id())
                        || MusicLibrary.DAILY30_PLAYLIST_ID.equals(playlist.id())
                        || RecentSongs.PLAYLIST_ID.equals(playlist.id())) {
                    continue;
                }
                display.add(playlist);
            }
        }

        // 当前选中的歌单仍存在时保留它。
        String currentId = selectedIndex >= 0 && selectedIndex < PLAYLISTS.size()
                ? PLAYLISTS.get(selectedIndex).id() : null;
        int index = -1;
        if (currentId != null) {
            for (int i = 0; i < display.size(); i++) {
                if (display.get(i).id().equals(currentId)) {
                    index = i;
                    break;
                }
            }
        }
        if (index < 0 && lastSelectedPlaylistId != null) {
            for (int i = 0; i < display.size(); i++) {
                if (display.get(i).id().equals(lastSelectedPlaylistId)) {
                    index = i;
                    break;
                }
            }
        }
        if (index < 0 && restorePending && rememberedPlaylist >= 0
                && rememberedPlaylist < display.size()) {
            index = rememberedPlaylist;
        }
        if (index < 0) {
            index = 0;
        }

        if (loggedIn) {
            // 预热“自己的歌单”缓存，使行菜单能立即做出判断。
            library.createdPlaylists().thenAccept(created -> Minecraft.getInstance().execute(() -> {
                CREATED_PLAYLISTS.clear();
                CREATED_PLAYLISTS.addAll(created == null ? List.of() : created);
            }));
        }
        PLAYLISTS.clear();
        PLAYLISTS.addAll(display);
        selectedIndex = Math.min(index, Math.max(0, display.size() - 1));
        refreshLists();
        if (initial || restorePending || SONGS.isEmpty()) {
            if (playlistList != null && restorePending) {
                playlistList.scrollTo(rememberedPlaylistScroll, false);
            }
            loadSongs(selectedIndex);
        } else if (currentId == null) {
            loadSongs(selectedIndex);
        }
    }

    /** 行点击：按 id 解析索引（重建后对象标识可能不同）。 */
    private static void selectPlaylist(PlaylistInfo playlist) {
        if (playlist == null) {
            return;
        }
        int index = PLAYLISTS.indexOf(playlist);
        if (index < 0) {
            for (int i = 0; i < PLAYLISTS.size(); i++) {
                if (PLAYLISTS.get(i).id().equals(playlist.id())) {
                    index = i;
                    break;
                }
            }
        }
        NanaMusicPlayer.LOGGER.info("[room] playlist click {} -> index {}", playlist.name(), index);
        if (index >= 0) {
            select(index);
        }
    }

    private static void select(int index) {
        if (index < 0 || index >= PLAYLISTS.size()) {
            return;
        }
        boolean same = index == selectedIndex;
        selectedIndex = index;
        lastSelectedPlaylistId = PLAYLISTS.get(index).id();
        if (isRoomSongsShown()) {
            MusicRoomPanel.leaveRoomSongsView();
        }
        refreshLists();
        // “最近播放”总是重新加载以取得最新顺序；其他歌单只在真正切换时
        // （或当前尚未显示任何歌曲时）才加载。
        boolean recent = RecentSongs.PLAYLIST_ID.equals(PLAYLISTS.get(index).id());
        if (!same || SONGS.isEmpty() || recent) {
            loadSongs(index, true);
        }
    }

    // ---------------------------------------------------------------- 歌曲

    private static void loadSongs(int index) {
        loadSongs(index, false);
    }

    /** {@code userAction}：玩家主动选择了歌单；后台刷新不能覆盖这次选择。 */
    private static void loadSongs(int index, boolean userAction) {
        if (isRoomSongsShown()) {
            if (!userAction) {
                return;   // 继续显示房间歌单，直到玩家主动离开
            }
            MusicRoomPanel.leaveRoomSongsView();
        }
        if (index < 0 || index >= PLAYLISTS.size()) {
            return;
        }
        PlaylistInfo playlist = PLAYLISTS.get(index);
        // 先立即显示磁盘缓存（长歌单过去会先闪一下空列表）。
        java.util.List<SongInfo> preload = MusicLibrary.get().cachedSongs(playlist.detailIdOrId());
        if (preload != null && !preload.isEmpty()) {
            fillSongs(playlist, preload);
        } else {
            SONGS = List.of();
            subtitle = "加载中...";
            if (songList != null) {
                songList.emptyText("");
                songList.items(List.of());
                songList.refresh();
            }
            refreshLists();
        }

        MusicLibrary library = MusicLibrary.get();
        if (RecentSongs.PLAYLIST_ID.equals(playlist.id())) {
            List<SongInfo> recent = RecentSongs.songs();
            List<SongInfo> enriched = new ArrayList<>(recent.size());
            for (SongInfo song : recent) {
                SongInfo loaded = library.findLoadedSong(song.mid());
                if (loaded != null && song.coverUrl().isEmpty()) {
                    enriched.add(new SongInfo(song.mid(), song.title(), song.artist(),
                            song.album(), song.durationSeconds(), loaded.coverUrl(), song.vipOnly()));
                } else {
                    enriched.add(song);
                }
            }
            fillSongs(playlist, enriched);
            return;
        }

        if (MusicLibrary.MILLION_PLAYLIST_ID.equals(playlist.id())) {
            List<SongInfo> cached = library.millionCachedSongs();
            if (cached != null && !cached.isEmpty()) {
                fillSongs(playlist, cached);
            }
            // 只有在当天缓存缺失或过期时，millionSongs() 才会访问网络。
            library.millionSongs().whenComplete((songs, error) ->
                    Minecraft.getInstance().execute(() -> {
                        if (selectedIndex != index) {
                            return;   // 请求执行期间已切换到其他歌单
                        }
                        if (error != null) {
                            NanaMusicPlayer.LOGGER.error(
                                    "[music] failed to refresh the official playlist", error);
                            if (cached == null || cached.isEmpty()) {
                                subtitle = "加载失败";
                                refreshLists();
                            }
                            return;
                        }
                        if (songs.isEmpty()) {
                            if (cached == null || cached.isEmpty()) {
                                subtitle = "暂无数据（需要登录）";
                                refreshLists();
                            }
                            return;
                        }
                        fillSongs(playlist, songs);
                        updatePlaylistRow(MusicLibrary.MILLION_PLAYLIST_ID, songs);
                    }));
            return;
        }

        if (MusicLibrary.DAILY30_PLAYLIST_ID.equals(playlist.id())) {
            List<SongInfo> cached = library.daily30CachedSongs();
            if (cached != null && !cached.isEmpty()) {
                fillSongs(playlist, cached);
            }
            library.daily30Songs().whenComplete((songs, error) ->
                    Minecraft.getInstance().execute(() -> {
                        if (selectedIndex != index) {
                            return;   // 请求执行期间已切换到其他歌单
                        }
                        if (error != null) {
                            NanaMusicPlayer.LOGGER.error(
                                    "[music] failed to load the daily playlist", error);
                            if (cached == null || cached.isEmpty()) {
                                subtitle = "加载失败";
                                refreshLists();
                            }
                            return;
                        }
                        if (songs.isEmpty()) {
                            if (cached == null || cached.isEmpty()) {
                                subtitle = "暂无数据（需要登录）";
                                refreshLists();
                            }
                            return;
                        }
                        fillSongs(playlist, songs);
                        updatePlaylistRow(MusicLibrary.DAILY30_PLAYLIST_ID, songs);
                    }));
            return;
        }

        if (MusicLibrary.LIKE_PLAYLIST_ID.equals(playlist.id())) {
            // 先立即显示缓存列表，再在后台刷新，使手机端（或另一客户端）
        // 做出的改动也能同步到这里。
        List<SongInfo> likedCached = library.likeCachedSongs();
        if (likedCached != null && !likedCached.isEmpty()) {
            fillSongs(playlist, likedCached);
        }
        library.refreshLikeSongs().whenComplete((songs, error) ->
                    Minecraft.getInstance().execute(() -> {
                        if (selectedIndex != index) {
                            return;
                        }
                        if (error != null) {
                            NanaMusicPlayer.LOGGER.error(
                                    "[music] failed to load the liked playlist", error);
                            subtitle = "加载失败";
                            refreshLists();
                            return;
                        }
                        if (songs.isEmpty()) {
                            subtitle = "暂无收藏";
                            refreshLists();
                            return;
                        }
                        fillSongs(playlist, songs);
                    }));
            return;
        }

        library.songs(playlist.detailIdOrId()).whenComplete((songs, error) ->
                Minecraft.getInstance().execute(() -> {
                    if (selectedIndex != index) {
                        return;
                    }
                    if (error != null) {
                        NanaMusicPlayer.LOGGER.error(
                                "[music] failed to load songs of {}", playlist.id(), error);
                        subtitle = "加载失败";
                        refreshLists();
                        return;
                    }
                    if (songs != null && songs.equals(SONGS)) {
                            return;   // 缓存命中：已有相同列表，跳过重绘
                        }
                        fillSongs(playlist, songs);
                }));
    }

    /** 刷新内置歌单在侧边栏中的行（数量与封面）。 */
    private static void updatePlaylistRow(String playlistId, List<SongInfo> songs) {
        if (songs == null) {
            return;
        }
        for (int i = 0; i < PLAYLISTS.size(); i++) {
            PlaylistInfo existing = PLAYLISTS.get(i);
            if (!existing.id().equals(playlistId)) {
                continue;
            }
            String cover = songs.isEmpty() ? "" : songs.get(0).coverUrl();
            PLAYLISTS.set(i, new PlaylistInfo(existing.id(), existing.name(),
                    existing.subtitle(), songs.size(), cover));
            if (playlistList != null) {
                playlistList.items(PLAYLISTS);
                playlistList.refresh();
            }
            return;
        }
    }

    private static void fillSongs(PlaylistInfo playlist, List<SongInfo> songs) {
        if (songs == null) {
            songs = List.of();
        }
        SONGS = List.copyOf(songs);
        if (songList != null) {
            songList.emptyText("这里还没有歌曲");
        }
        int totalSeconds = songs.stream().mapToInt(SongInfo::durationSeconds).sum();
        subtitle = songs.size() + " 首歌曲 · 共 " + Math.max(1, totalSeconds / 60) + " 分钟";
        refreshLists();
        if (songList != null) {
            String playlistId = playlist == null ? null : playlist.id();
            boolean samePlaylist = playlistId != null && playlistId.equals(lastFilledPlaylist);
            if (restorePending) {
                songList.scrollTo(rememberedSongScroll, false);
                restorePending = false;
            } else if (samePlaylist) {
                // 同一歌单再次填充（缓存到网络、封面刷新等）：保持当前位置，
                // 不要跳回顶部。
                songList.scrollTo(rememberedSongScroll, false);
            } else {
                songList.scrollTo(0f, false);   // 确实切换了歌单
            }
            lastFilledPlaylist = playlistId;
        }
    }

    /** 滑入动画时长（毫秒）。 */
    private static final long PAGE_SLIDE_MS = 220L;

    /** 窗口重新打开期间不播放滑动动画。 */
    private static boolean skipPageSlide;
    private static String pageSlideId;
    private static float pageSlideFrom;
    private static long pageSlideStart;

    /** 先把页面放到起始偏移处作为动画起点，然后滑入。 */
    private static void startPageSlide(String id, float direction) {
        if (skipPageSlide) {
            pageSlideId = null;
            return;
        }
        UiElement element = find(id);
        if (element == null) {
            pageSlideId = null;
            return;
        }
        float width = element.width();
        pageSlideFrom = (width > 1f ? width : 200f) * PAGE_SLIDE_RATIO * direction;
        pageSlideId = id;
        pageSlideStart = System.currentTimeMillis();
        applyPageSlide(element, 0f);
    }

    /** 每帧：推进滑入动画。 */
    private static void tickPageSlide() {
        if (pageSlideId == null) {
            return;
        }
        UiElement element = find(pageSlideId);
        if (element == null) {
            pageSlideId = null;
            return;
        }
        float t = (System.currentTimeMillis() - pageSlideStart) / (float) PAGE_SLIDE_MS;
        if (t >= 1f) {
            applyPageSlide(element, 1f);
            pageSlideId = null;
            return;
        }
        applyPageSlide(element, t);
    }

    private static void applyPageSlide(UiElement element, float progress) {
        float p = Math.max(0f, Math.min(1f, progress));
        float eased = 1f - (1f - p) * (1f - p);
        element.setStyle(element.inlineStyle().toBuilder()
                .set(Styles.OPACITY, Math.min(1f, p * 1.8f))
                .set(Styles.TRANSLATE_X, pageSlideFrom * (1f - eased))
                .build());
    }

    /** 当前激活列表页签下方的磨砂高亮（发现 / 歌单）。 */
    private static void ensureTabHighlight() {
        if (tabHighlight != null) {
            return;
        }
        UiElement tabs = find("playlists-tabs");
        UiElement discoverTab = find("tab-discover");
        UiElement playlistsTab = find("tab-playlists");
        if (tabs == null || discoverTab == null || playlistsTab == null) {
            return;
        }
        tabHighlight = new TabHighlight(tabs, discoverTab, playlistsTab,
                () -> DISCOVER_TAB.peek());
        tabHighlight.absolute(0f, 0f);
        tabHighlight.width(Dim.FILL);
        tabHighlight.height(Dim.FILL);
        tabs.addChild(0, tabHighlight);
    }

    /** 左侧功能栏「搜索 / 主页 / 房间」的选中高亮。 */
    private static void ensureRailHighlight() {
        if (railHighlight != null) {
            return;
        }
        UiElement rail = find("rail");
        UiElement searchBtn = find("search-button");
        UiElement mainBtn = find("main-button");
        UiElement roomBtn = find("room-button");
        if (rail == null || searchBtn == null || mainBtn == null || roomBtn == null) {
            return;
        }
        railHighlight = new RailHighlight(rail, searchBtn, mainBtn, roomBtn, () -> {
            if (SearchPanel.searchMode().peek()) {
                return 0;
            }
            if (MusicRoomPanel.lobbyOpen().peek() || MusicRoomPanel.roomOpen().peek()) {
                return 2;
            }
            return 1;
        });
        railHighlight.absolute(0f, 0f);
        railHighlight.width(Dim.FILL);
        railHighlight.height(Dim.FILL);
        rail.addChild(0, railHighlight);
    }

    /** 截断标签，使其不会溢出播放栏。 */
    private static String clip(String text, int max) {
        if (text == null) {
            return "";
        }
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Math.max(0, max - 1)) + "…";
    }

    static UiElement find(String id) {
        return root == null || root.content() == null ? null : root.content().findById(id);
    }

    static void setText(String id, String text) {
        UiElement element = find(id);
        if (element instanceof Label label) {
            label.text(text);
        } else if (element instanceof io.github.ssbaxys.lumina.widget.Button button) {
            button.text(text);
        }
    }

    private static String esc(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    /**
     * 手机确认后凭据需要片刻才会可用；延迟后尝试 completeLogin，失败时再短暂重试。
     * 当前二维码登录流程在 tickQrLogin() 中内联处理，此方法未被调用。
     */
    private static void completeQrLogin(long delayMs) {
        java.util.concurrent.CompletableFuture
                .runAsync(() -> {
                        },
                        java.util.concurrent.CompletableFuture.delayedExecutor(
                                delayMs, java.util.concurrent.TimeUnit.MILLISECONDS))
                .thenRun(() -> Minecraft.getInstance().execute(() -> {
                    MusicLibrary.get().completeLogin().thenAccept(ok ->
                            Minecraft.getInstance().execute(() -> {
                                if (!ok) {
                                    if (delayMs < 600L) {
                                        completeQrLogin(400L);
                                    } else {
                                        setText("qr-status", "登录失败，请重试");
                                    }
                                    return;
                                }
                                afterLogin();
                            }));
                }));
    }
}

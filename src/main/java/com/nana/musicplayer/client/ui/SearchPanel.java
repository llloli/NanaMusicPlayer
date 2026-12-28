package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.geom.Insets;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.reactive.Signal;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextMetrics;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.VirtualList;
import net.minecraft.client.Minecraft;

import com.nana.musicplayer.music.AlbumInfo;
import com.nana.musicplayer.music.MusicLibrary;
import com.nana.musicplayer.music.PlaylistInfo;
import com.nana.musicplayer.music.QueuePageSource;
import com.nana.musicplayer.music.SingerInfo;
import com.nana.musicplayer.music.SongInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * 内联搜索界面：搜索框 + 歌单/专辑/歌手三个 tab，右侧展示歌曲。
 *
 * <p>无论当前 tab 是什么，点搜索都会把关键词的歌曲结果放到右侧；左侧列表按 tab 展示
 * 歌单 / 专辑 / 歌手，点击某一项后右侧切换为该歌单 / 专辑 / 歌手的歌曲，标题和数量同步。
 * 直接点击搜索结果的歌曲时，会把它插入当前播放队列的当前播放项之后并立即播放；从歌单 / 专辑 /
 * 歌手详情进入的歌曲列表仍按整张列表替换队列。</p>
 *
 * <p>状态都保存在 static 字段里，窗口关闭重开后由 {@link PlayerWindow} 调用 {@link #ensure()}
 * 恢复列表，因此搜索关键词、结果和当前查看的详情都会保留。</p>
 */
final class SearchPanel {
    /** 搜索界面是否打开（与主界面 / 房间页互斥）。 */
    private static final Signal<Boolean> SEARCH_MODE = Signal.of(false);
    /** 是否正在查看某个歌单 / 专辑 / 歌手的歌曲。 */
    private static final Signal<Boolean> SEARCH_IN_DETAIL = Signal.of(false);
    private static final Signal<String> QUERY = Signal.of("");
    /** 左侧 tab：0=歌单，1=专辑，2=歌手。 */
    private static final Signal<Integer> SEARCH_TAB = Signal.of(0);
    /** 歌手详情里是否显示「最热/最新」排序按钮。 */
    private static final Signal<Boolean> SEARCH_SORT_VISIBLE = Signal.of(false);

    private static final int PAGE_SIZE = 10;
    private static final int TAB_PLAYLIST = 0;
    private static final int TAB_ALBUM = 1;
    private static final int TAB_SINGER = 2;

    private enum Detail { NONE, PLAYLIST, ALBUM, SINGER }

    private static Detail detail = Detail.NONE;
    private static int tab = TAB_PLAYLIST;

    // 歌曲搜索结果（分页）。
    private static List<SongInfo> songResults = List.of();
    private static int songPage = 1;
    private static boolean songExhausted;
    private static boolean songLoading;

    // 左侧三类结果：按页流式追加并去重（不阻塞首批结果的显示）。
    private static List<PlaylistInfo> playlistResults = new ArrayList<>();
    private static final java.util.Set<String> playlistSeen = new java.util.HashSet<>();
    private static boolean playlistLoading;
    private static int playlistPage = 1;
    private static boolean playlistExhausted;
    private static List<AlbumInfo> albumResults = new ArrayList<>();
    private static final java.util.Set<String> albumSeen = new java.util.HashSet<>();
    private static boolean albumLoading;
    private static int albumPage = 1;
    private static boolean albumExhausted;
    private static List<SingerInfo> singerResults = new ArrayList<>();
    private static final java.util.Set<String> singerSeen = new java.util.HashSet<>();
    private static boolean singerLoading;
    private static int singerPage = 1;
    private static boolean singerExhausted;

    // 当前搜索会话里各部分是否已经搜过（切换 tab 时复用缓存，不重复请求）。
    private static boolean songLoaded;
    private static boolean playlistLoaded;
    private static boolean albumLoaded;
    private static boolean singerLoaded;

    // 歌手歌曲分页：接口每页硬上限 30 首，滚动到底继续翻页。
    private static final int SINGER_PAGE_SIZE = 30;
    private static final int ALBUM_PAGE_SIZE = 50;
    /** 歌单详情接口每页 500 首（与 HttpMusicSource 的分页请求一致）。 */
    private static final int PLAYLIST_PAGE_SIZE = 500;
    private static int singerSongsPage = 1;
    private static boolean singerSongsExhausted;
    private static boolean singerSongsLoading;

    // 歌手歌曲的排序（1=最热，0=最新）与两份缓存，切换排序时复用，不重复请求。
    private static int sortOrder = 1;
    private static List<SongInfo> singerSongsHot = List.of();
    private static List<SongInfo> singerSongsNew = List.of();
    private static int singerPageHot = 1;
    private static int singerPageNew = 1;
    private static boolean singerExhaustedHot;
    private static boolean singerExhaustedNew;

    // 当前查看的详情。
    private static PlaylistInfo viewingPlaylist;
    private static List<SongInfo> viewingPlaylistSongs = List.of();
    private static AlbumInfo viewingAlbum;
    private static List<SongInfo> viewingAlbumSongs = List.of();
    private static SingerInfo viewingSinger;
    private static List<SongInfo> viewingSingerSongs = List.of();

    // 窗口重开时的滚动位置记忆。
    private static float rememberedSongScroll;
    private static float rememberedPlaylistScroll;
    private static float rememberedAlbumScroll;
    private static float rememberedSingerScroll;

    // 列表与高亮。
    private static VirtualList<PlaylistInfo> playlistList;
    private static VirtualList<AlbumInfo> albumList;
    private static VirtualList<SingerInfo> singerList;

    /** 列表首行的空占位：可随列表滚动，但不绘制、不可点击/右键。 */
    private static final PlaylistInfo PLACEHOLDER_PLAYLIST = new PlaylistInfo("", "", "", 0, "");
    private static final AlbumInfo PLACEHOLDER_ALBUM = new AlbumInfo("", "", "", "", "");
    private static final SingerInfo PLACEHOLDER_SINGER = new SingerInfo("", "", "", 0);
    private static VirtualList<SongInfo> songList;
    private static PlaylistSelectionHighlight playlistHighlight;
    private static PlaylistSelectionHighlight albumHighlight;
    private static PlaylistSelectionHighlight singerHighlight;
    private static PlaylistSelectionHighlight songHighlight;
    private static TabHighlight tabHighlight;

    private static String keyword = "";

    private SearchPanel() {
    }

    // ---------------------------------------------------------------- 信号

    static Signal<Boolean> searchMode() {
        return SEARCH_MODE;
    }

    static Signal<Boolean> searchInDetail() {
        return SEARCH_IN_DETAIL;
    }

    static Signal<String> query() {
        return QUERY;
    }

    static Signal<Integer> searchTab() {
        return SEARCH_TAB;
    }

    static Signal<Boolean> searchSortVisible() {
        return SEARCH_SORT_VISIBLE;
    }

    // ---------------------------------------------------------------- 打开 / 关闭

    /** 进入搜索界面：隐藏主列表与房间页，复用左右两列展示搜索结果。 */
    static void open() {
        MusicRoomPanel.forgetPage();
        PlayerWindow.setMainVisible(false);
        SEARCH_MODE.set(true);
        ensure();
    }

    /** 退出搜索界面，回到主界面（由 show-main / show-rooms 触发）。 */
    static void close() {
        SEARCH_MODE.set(false);
        PlayerWindow.showMainPageOnly();
        // 主动离开搜索页面：清空关键词与结果，保证下次打开是空的。
        // （关闭窗口再打开走 reset()，不清空，用于状态记忆。）
        clearResults();
    }

    /** 清空关键词、结果与详情，重置分页与滚动记忆。 */
    private static void clearResults() {
        QUERY.set("");
        keyword = "";
        songResults = List.of();
        playlistResults.clear();
        playlistSeen.clear();
        albumResults.clear();
        albumSeen.clear();
        singerResults.clear();
        singerSeen.clear();
        songPage = 1;
        songExhausted = false;
        songLoading = false;
        playlistLoading = false;
        playlistPage = 1;
        playlistExhausted = false;
        albumLoading = false;
        albumPage = 1;
        albumExhausted = false;
        singerLoading = false;
        singerPage = 1;
        singerExhausted = false;
        songLoaded = false;
        playlistLoaded = false;
        albumLoaded = false;
        singerLoaded = false;
        clearDetail();
        rememberedSongScroll = 0f;
        rememberedPlaylistScroll = 0f;
        rememberedAlbumScroll = 0f;
        rememberedSingerScroll = 0f;
        // 清空界面上的列表：离开搜索页后不残留上次搜索的内容。
        if (playlistList != null) {
            playlistList.items(List.of());
            playlistList.emptyText("搜索歌单");
            playlistList.refresh();
        }
        if (albumList != null) {
            albumList.items(List.of());
            albumList.emptyText("搜索专辑");
            albumList.refresh();
        }
        if (singerList != null) {
            singerList.items(List.of());
            singerList.emptyText("搜索歌手");
            singerList.refresh();
        }
        if (songList != null) {
            songList.items(List.of());
            songList.emptyText("输入关键词后点击搜索");
            songList.refresh();
        }
        updateTitle();
    }

    private static void clearDetail() {
        detail = Detail.NONE;
        viewingPlaylist = null;
        viewingPlaylistSongs = List.of();
        viewingAlbum = null;
        viewingAlbumSongs = List.of();
        viewingSinger = null;
        viewingSingerSongs = List.of();
        singerSongsPage = 1;
        singerSongsExhausted = false;
        singerSongsLoading = false;
        sortOrder = 1;
        singerSongsHot = List.of();
        singerSongsNew = List.of();
        singerPageHot = 1;
        singerPageNew = 1;
        singerExhaustedHot = false;
        singerExhaustedNew = false;
        SEARCH_SORT_VISIBLE.set(false);
        SEARCH_IN_DETAIL.set(false);
        clearLeftSelections();
    }

    // ---------------------------------------------------------------- 页签

    /** 切换左侧 tab（0=歌单，1=专辑，2=歌手）。 */
    static void selectTab(int value) {
        int next = Math.max(TAB_PLAYLIST, Math.min(TAB_SINGER, value));
        if (next == tab) {
            return;
        }
        tab = next;
        SEARCH_TAB.set(next);
        updateTabStyles();
        if (detail != Detail.NONE) {
            clearDetail();
            updateTitle();
            refreshSongItems();
        }
        // 切换后该 tab 还没搜过：自动补一次（只搜该 tab 的内容，不重复搜歌曲）。
        ensureCurrentTabLoaded();
    }

    /** 当前 tab 还没有搜索结果时自动请求一次（关键词为空或已经搜过则跳过）。 */
    private static void ensureCurrentTabLoaded() {
        if (keyword.isEmpty()) {
            return;
        }
        switch (tab) {
            case TAB_ALBUM -> {
                if (!albumLoaded && !albumLoading) {
                    fetchAlbums(1);
                }
            }
            case TAB_SINGER -> {
                if (!singerLoaded && !singerLoading) {
                    fetchSingers(1);
                }
            }
            default -> {
                if (!playlistLoaded && !playlistLoading) {
                    fetchPlaylists(1);
                }
            }
        }
    }

    private static void updateTabStyles() {
        int active = PlayerWindow.cssColor("--nana-text", 0xFF000000);
        int muted = PlayerWindow.cssColor("--nana-muted", 0xFF808080);
        tabStyle("search-tab-playlist-label", tab == TAB_PLAYLIST, active, muted);
        tabStyle("search-tab-album-label", tab == TAB_ALBUM, active, muted);
        tabStyle("search-tab-singer-label", tab == TAB_SINGER, active, muted);
    }

    private static void tabStyle(String id, boolean active, int activeColor, int mutedColor) {
        UiElement label = PlayerWindow.find(id);
        if (label == null) {
            return;
        }
        label.setStyle(label.inlineStyle().toBuilder()
                .set(Styles.TEXT_COLOR, active ? activeColor : mutedColor)
                .build());
    }

    // ---------------------------------------------------------------- 搜索

    static void doSearch() {
        String query = QUERY.peek() == null ? "" : QUERY.peek().trim();
        if (query.isEmpty()) {
            Toast.show("请输入关键词");
            return;
        }
        keyword = query;
        songPage = 1;
        songExhausted = false;
        songResults = List.of();
        playlistResults.clear();
        playlistSeen.clear();
        albumResults.clear();
        albumSeen.clear();
        singerResults.clear();
        singerSeen.clear();
        // 上一次搜索可能还在请求中：清掉 loading 标记，否则新的搜索会被 guard 直接跳过。
        playlistLoading = false;
        playlistPage = 1;
        playlistExhausted = false;
        albumLoading = false;
        albumPage = 1;
        albumExhausted = false;
        singerLoading = false;
        singerPage = 1;
        singerExhausted = false;
        songLoaded = false;
        playlistLoaded = false;
        albumLoaded = false;
        singerLoaded = false;
        clearDetail();
        updateTitle();
        if (songList != null) {
            songList.emptyText("搜索中...");
            songList.items(List.of());
            songList.refresh();
        }
        if (playlistList != null) {
            playlistList.emptyText("搜索中...");
            playlistList.items(List.of());
            playlistList.refresh();
        }
        if (albumList != null) {
            albumList.emptyText("搜索中...");
            albumList.items(List.of());
            albumList.refresh();
        }
        if (singerList != null) {
            singerList.emptyText("搜索中...");
            singerList.items(List.of());
            singerList.refresh();
        }
        // 右侧歌曲永远搜索。
        fetchSongPage(1, true);
        // 左侧只搜索当前 tab。
        switch (tab) {
            case TAB_ALBUM -> fetchAlbums(1);
            case TAB_SINGER -> fetchSingers(1);
            default -> fetchPlaylists(1);
        }
    }

    private static void fetchSongPage(int page, boolean replace) {
        songLoading = true;
        updateMoreHint();
        // 快照当前关键词：发起新搜索后，旧请求的结果直接丢弃，不能覆盖新列表。
        final String requestKeyword = keyword;
        MusicLibrary.get().search(requestKeyword, page).whenComplete((songs, error) ->
                Minecraft.getInstance().execute(() -> {
                    if (!requestKeyword.equals(keyword)) {
                        return;
                    }
                    songLoading = false;
                    if (error != null) {
                        if (songResults.isEmpty() && songList != null) {
                            songList.emptyText("搜索失败");
                            songList.refresh();
                        }
                        return;
                    }
                    List<SongInfo> got = songs == null ? List.of() : List.copyOf(songs);
                    if (replace) {
                        songResults = got;
                        if (songList != null) {
                            songList.scrollTo(0f, false);
                        }
                    } else {
                        List<SongInfo> merged = new ArrayList<>(songResults);
                        merged.addAll(got);
                        songResults = List.copyOf(merged);
                    }
                    if (got.size() < PAGE_SIZE) {
                        songExhausted = true;
                    }
                    songLoaded = true;
                    if (songList != null) {
                        songList.emptyText("没有找到歌曲");
                        songList.items(currentSongs());
                        songList.refresh();
                    }
                    updateCount();
                }));
    }

    private static void fetchPlaylists(int page) {
        if (playlistLoading) {
            return;
        }
        playlistLoading = true;
        playlistLoaded = true;
        // 快照当前关键词：请求返回时如果用户已经换了关键词，旧结果要丢弃，不能污染新列表。
        final String requestKeyword = keyword;
        if (page <= 1) {
            playlistPage = 1;
            playlistExhausted = false;
            playlistSeen.clear();
            playlistResults.clear();
            playlistResults.add(PLACEHOLDER_PLAYLIST);
            if (playlistList != null) {
                playlistList.emptyText("");
                playlistList.items(playlistResults);
                playlistList.refresh();
            }
        }
        MusicLibrary.get().searchPlaylists(requestKeyword, page).whenComplete((playlists, error) ->
                Minecraft.getInstance().execute(() -> {
                    if (!requestKeyword.equals(keyword)) {
                        return;
                    }
                    playlistLoading = false;
                    if (error != null) {
                        if (playlistResults.isEmpty() && playlistList != null) {
                            playlistList.emptyText("没有找到歌单");
                            playlistList.refresh();
                        }
                        return;
                    }
                    List<PlaylistInfo> got = playlists == null ? List.of() : playlists;
                    boolean changed = false;
                    for (PlaylistInfo item : got) {
                        if (item != null && playlistSeen.add(item.id())) {
                            playlistResults.add(item);
                            changed = true;
                        }
                    }
                    // 每页 10 条：不满一页或没有新增，就是最后一页。
                    if (got.size() < 10 || !changed) {
                        playlistExhausted = true;
                    }
                    if (playlistList != null) {
                        if (playlistResults.isEmpty()) {
                            playlistList.emptyText("没有找到歌单");
                        }
                        playlistList.items(playlistResults);
                        playlistList.refresh();
                    }
                }));
    }

    private static void fetchAlbums(int page) {
        if (albumLoading) {
            return;
        }
        albumLoading = true;
        albumLoaded = true;
        final String requestKeyword = keyword;
        if (page <= 1) {
            albumPage = 1;
            albumExhausted = false;
            albumSeen.clear();
            albumResults.clear();
            albumResults.add(PLACEHOLDER_ALBUM);
            if (albumList != null) {
                albumList.emptyText("");
                albumList.items(albumResults);
                albumList.refresh();
            }
        }
        MusicLibrary.get().source().fetchSearchAlbums(requestKeyword, page)
                .whenComplete((albums, error) -> Minecraft.getInstance().execute(() -> {
                    if (!requestKeyword.equals(keyword)) {
                        return;
                    }
                    albumLoading = false;
                    if (error != null) {
                        if (albumResults.isEmpty() && albumList != null) {
                            albumList.emptyText("没有找到专辑");
                            albumList.refresh();
                        }
                        return;
                    }
                    List<AlbumInfo> got = albums == null ? List.of() : albums;
                    boolean changed = false;
                    for (AlbumInfo item : got) {
                        if (item != null && albumSeen.add(item.mid())) {
                            albumResults.add(item);
                            changed = true;
                        }
                    }
                    if (got.size() < 10 || !changed) {
                        albumExhausted = true;
                    }
                    if (albumList != null) {
                        if (albumResults.isEmpty()) {
                            albumList.emptyText("没有找到专辑");
                        }
                        albumList.items(albumResults);
                        albumList.refresh();
                    }
                }));
    }

    private static void fetchSingers(int page) {
        if (singerLoading) {
            return;
        }
        singerLoading = true;
        singerLoaded = true;
        final String requestKeyword = keyword;
        if (page <= 1) {
            singerPage = 1;
            singerExhausted = false;
            singerSeen.clear();
            singerResults.clear();
            singerResults.add(PLACEHOLDER_SINGER);
            if (singerList != null) {
                singerList.emptyText("");
                singerList.items(singerResults);
                singerList.refresh();
            }
        }
        MusicLibrary.get().source().fetchSearchSingers(requestKeyword, page)
                .whenComplete((singers, error) -> Minecraft.getInstance().execute(() -> {
                    if (!requestKeyword.equals(keyword)) {
                        return;
                    }
                    singerLoading = false;
                    if (error != null) {
                        if (singerResults.isEmpty() && singerList != null) {
                            singerList.emptyText("没有找到歌手");
                            singerList.refresh();
                        }
                        return;
                    }
                    List<SingerInfo> got = singers == null ? List.of() : singers;
                    boolean changed = false;
                    for (SingerInfo item : got) {
                        if (item != null && singerSeen.add(item.mid())) {
                            singerResults.add(item);
                            changed = true;
                        }
                    }
                    if (got.size() < 10 || !changed) {
                        singerExhausted = true;
                    }
                    if (singerList != null) {
                        if (singerResults.isEmpty()) {
                            singerList.emptyText("没有找到歌手");
                        }
                        singerList.items(singerResults);
                        singerList.refresh();
                    }
                }));
    }

    /** 歌曲列表滚动到底时加载下一页（歌曲搜索结果 / 歌手歌曲）。 */
    private static void maybeLoadMoreSongs() {
        if (!SEARCH_MODE.peek() || songList == null) {
            return;
        }
        boolean atBottom = songList.maxScroll() > 0f
                && songList.scrollOffset() >= songList.maxScroll() - 4f;
        if (!atBottom) {
            return;
        }
        if (detail == Detail.SINGER) {
            // 歌手歌曲接口每页上限 30 首，滚动到底继续翻页（按当前排序的分页状态）。
            int page = sortOrder == 1 ? singerPageHot : singerPageNew;
            boolean exhausted = sortOrder == 1 ? singerExhaustedHot : singerExhaustedNew;
            if (singerSongsLoading || exhausted || viewingSinger == null) {
                return;
            }
            loadSingerSongs(viewingSinger, page + 1, false);
            return;
        }
        if (detail != Detail.NONE || songLoading || songExhausted
                || songResults.size() < PAGE_SIZE) {
            return;
        }
        songPage++;
        fetchSongPage(songPage, false);
    }

    /** 左侧分类列表（歌单/专辑/歌手）滚动到底时加载下一页：每页 10 条。 */
    private static void maybeLoadMoreCategories() {
        switch (tab) {
            case TAB_ALBUM -> {
                if (albumList != null && !albumLoading && !albumExhausted
                        && atBottom(albumList)) {
                    albumPage++;
                    fetchAlbums(albumPage);
                }
            }
            case TAB_SINGER -> {
                if (singerList != null && !singerLoading && !singerExhausted
                        && atBottom(singerList)) {
                    singerPage++;
                    fetchSingers(singerPage);
                }
            }
            default -> {
                if (playlistList != null && !playlistLoading && !playlistExhausted
                        && atBottom(playlistList)) {
                    playlistPage++;
                    fetchPlaylists(playlistPage);
                }
            }
        }
    }

    private static boolean atBottom(VirtualList<?> list) {
        return list.maxScroll() > 0f && list.scrollOffset() >= list.maxScroll() - 4f;
    }

    // ---------------------------------------------------------------- 打开详情

    /** 点击搜索到的歌单：加载其歌曲并展示到右侧，标题改为歌单名。 */
    static void openPlaylist(PlaylistInfo playlist) {
        if (playlist == null || playlist.id().isEmpty()) {
            return;
        }
        detail = Detail.PLAYLIST;
        viewingPlaylist = playlist;
        viewingPlaylistSongs = List.of();
        SEARCH_IN_DETAIL.set(true);
        selectLeft(playlistList, playlistHighlight, indexOfPlaylist(playlist));
        updateTitle();
        showLoading();
        MusicLibrary.get().source().fetchPlaylistSongs(playlist.detailIdOrId())
                .whenComplete((songs, error) -> Minecraft.getInstance().execute(() -> {
                    if (detail != Detail.PLAYLIST || viewingPlaylist != playlist) {
                        return;
                    }
                    viewingPlaylistSongs = error != null || songs == null
                            ? List.of() : List.copyOf(songs);
                    showDetailSongs(error != null, viewingPlaylistSongs);
                }));
    }

    /** 点击搜索到的专辑：加载其歌曲并展示到右侧，标题改为专辑名。 */
    static void openAlbum(AlbumInfo album) {
        if (album == null || album.mid().isEmpty()) {
            return;
        }
        detail = Detail.ALBUM;
        viewingAlbum = album;
        viewingAlbumSongs = List.of();
        SEARCH_IN_DETAIL.set(true);
        selectLeft(albumList, albumHighlight, indexOfAlbum(album));
        updateTitle();
        showLoading();
        MusicLibrary.get().source().fetchAlbumSongs(album.mid(), 1)
                .whenComplete((songs, error) -> Minecraft.getInstance().execute(() -> {
                    if (detail != Detail.ALBUM || viewingAlbum != album) {
                        return;
                    }
                    viewingAlbumSongs = error != null || songs == null
                            ? List.of() : List.copyOf(songs);
                    showDetailSongs(error != null, viewingAlbumSongs);
                }));
    }

    /** 点击搜索到的歌手：先加载第一页歌曲，滚动到底继续翻页（接口每页上限 30 首）。 */
    static void openSinger(SingerInfo singer) {
        if (singer == null || singer.mid().isEmpty()) {
            return;
        }
        detail = Detail.SINGER;
        viewingSinger = singer;
        viewingSingerSongs = List.of();
        singerSongsPage = 1;
        singerSongsExhausted = false;
        singerSongsLoading = false;
        sortOrder = 1;
        singerSongsHot = List.of();
        singerSongsNew = List.of();
        singerPageHot = 1;
        singerPageNew = 1;
        singerExhaustedHot = false;
        singerExhaustedNew = false;
        SEARCH_IN_DETAIL.set(true);
        SEARCH_SORT_VISIBLE.set(true);
        selectLeft(singerList, singerHighlight, indexOfSinger(singer));
        updateSortLabel();
        updateTitle();
        showLoading();
        loadSingerSongs(singer, 1, true);
    }

    /** 点击标题右侧的排序按钮：最热 ↔ 最新，命中缓存则不重新请求。 */
    static void toggleSortOrder() {
        if (detail != Detail.SINGER || viewingSinger == null) {
            return;
        }
        sortOrder = sortOrder == 1 ? 0 : 1;
        updateSortLabel();
        List<SongInfo> cached = sortOrder == 1 ? singerSongsHot : singerSongsNew;
        if (!cached.isEmpty()) {
            viewingSingerSongs = cached;
            if (songList != null) {
                songList.items(cached);
                songList.refresh();
            }
            updateCount();
            return;
        }
        viewingSingerSongs = List.of();
        showLoading();
        loadSingerSongs(viewingSinger, 1, true);
    }

    /** 更新排序按钮文字。 */
    private static void updateSortLabel() {
        PlayerWindow.setText("search-sort-label", sortOrder == 1 ? "最热" : "最新");
    }

    /** 加载歌手歌曲的某一页；replace=true 时替换列表，否则追加。 */
    private static void loadSingerSongs(SingerInfo singer, int page, boolean replace) {
        if (singerSongsLoading) {
            return;
        }
        int order = sortOrder;
        List<SongInfo> current = order == 1 ? singerSongsHot : singerSongsNew;
        singerSongsLoading = true;
        updateMoreHint();
        MusicLibrary.get().source().fetchSingerSongs(singer.mid(), page, order)
                .whenComplete((songs, error) -> Minecraft.getInstance().execute(() -> {
                    singerSongsLoading = false;
                    // 排序已切换或换了歌手：丢弃这次结果，避免把旧排序写回列表。
                    if (detail != Detail.SINGER || viewingSinger != singer || sortOrder != order) {
                        return;
                    }
                    if (replace && error != null) {
                        viewingSingerSongs = List.of();
                        showDetailSongs(true, viewingSingerSongs);
                        return;
                    }
                    List<SongInfo> got = songs == null ? List.of() : List.copyOf(songs);
                    List<SongInfo> merged;
                    if (replace) {
                        merged = got;
                    } else {
                        List<SongInfo> combined = new ArrayList<>(current);
                        combined.addAll(got);
                        merged = List.copyOf(combined);
                    }
                    boolean exhausted = got.size() < SINGER_PAGE_SIZE;
                    if (order == 1) {
                        singerSongsHot = merged;
                        singerPageHot = page;
                        singerExhaustedHot = exhausted;
                    } else {
                        singerSongsNew = merged;
                        singerPageNew = page;
                        singerExhaustedNew = exhausted;
                    }
                    viewingSingerSongs = merged;
                    if (replace) {
                        showDetailSongs(false, viewingSingerSongs);
                    } else {
                        if (songList != null) {
                            songList.items(viewingSingerSongs);
                            songList.refresh();
                        }
                        updateCount();
                    }
                }));
    }

    /** 返回歌曲搜索结果（标题恢复为 搜索"关键词"）。 */
    static void backToSearchResults() {
        if (detail == Detail.NONE) {
            return;
        }
        clearDetail();
        updateTitle();
        refreshSongItems();
    }

    private static void showLoading() {
        if (songList != null) {
            songList.emptyText("加载中...");
            songList.items(List.of());
            songList.refresh();
        }
        updateCount();
    }

    private static void showDetailSongs(boolean failed, List<SongInfo> songs) {
        if (songList != null) {
            songList.emptyText(failed ? "加载失败" : "这里还没有歌曲");
            songList.items(songs);
            songList.refresh();
        }
        updateCount();
    }

    /** 刷新右侧歌曲列表为当前应显示的数据。 */
    private static void refreshSongItems() {
        if (songList == null) {
            return;
        }
        songList.emptyText("没有找到歌曲");
        songList.items(currentSongs());
        songList.refresh();
        updateCount();
    }

    private static void selectLeft(VirtualList<?> list, PlaylistSelectionHighlight highlight, int index) {
        if (index < 0) {
            return;
        }
        if (list != null) {
            list.select(index);
        }
        if (highlight != null) {
            highlight.index(index);
        }
    }

    private static void clearLeftSelections() {
        if (playlistList != null) {
            playlistList.select(-1);
        }
        if (albumList != null) {
            albumList.select(-1);
        }
        if (singerList != null) {
            singerList.select(-1);
        }
        if (playlistHighlight != null) {
            playlistHighlight.index(-1);
        }
        if (albumHighlight != null) {
            albumHighlight.index(-1);
        }
        if (singerHighlight != null) {
            singerHighlight.index(-1);
        }
    }

    private static int indexOfPlaylist(PlaylistInfo playlist) {
        for (int i = 0; i < playlistResults.size(); i++) {
            if (playlistResults.get(i).id().equals(playlist.id())) {
                return i;
            }
        }
        return -1;
    }

    private static int indexOfAlbum(AlbumInfo album) {
        for (int i = 0; i < albumResults.size(); i++) {
            if (albumResults.get(i).mid().equals(album.mid())) {
                return i;
            }
        }
        return -1;
    }

    private static int indexOfSinger(SingerInfo singer) {
        for (int i = 0; i < singerResults.size(); i++) {
            if (singerResults.get(i).mid().equals(singer.mid())) {
                return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- 标题 / 数量

    private static void updateTitle() {
        String title = switch (detail) {
            case PLAYLIST -> viewingPlaylist == null ? "搜索结果" : viewingPlaylist.name();
            case ALBUM -> viewingAlbum == null ? "搜索结果" : viewingAlbum.name();
            case SINGER -> viewingSinger == null ? "搜索结果" : viewingSinger.name();
            default -> keyword.isEmpty() ? "搜索结果" : "搜索\"" + keyword + "\"";
        };
        PlayerWindow.setText("search-songs-title", title);
        updateCount();
    }

    /** 更新标题最右侧的歌曲数量与下方的加载提示。 */
    private static void updateCount() {
        PlayerWindow.setText("search-songs-count", currentSongs().size() + " 首");
        updateMoreHint();
    }

    /** 数量下方的加载提示：还能加载 -> 下拉加载更多；加载中 -> 加载中…；到底 -> 已加载全部。 */
    private static void updateMoreHint() {
        boolean loading = switch (detail) {
            case SINGER -> singerSongsLoading;
            case NONE -> songLoading;
            default -> false;
        };
        if (currentSongs().isEmpty() && !loading) {
            PlayerWindow.setText("search-more-hint", "");
            return;
        }
        String hint = switch (detail) {
            case SINGER -> {
                boolean exhausted = sortOrder == 1 ? singerExhaustedHot : singerExhaustedNew;
                yield exhausted ? "已加载全部"
                        : (singerSongsLoading ? "加载中…" : "下拉加载更多");
            }
            case NONE -> songExhausted ? "已加载全部"
                    : (songLoading ? "加载中…" : "下拉加载更多");
            // 歌单详情会一次拉完后端分页（最多 12 页 × 500 首）；专辑只展示第一页（50 首），
            // 剩余歌曲由播放队列的远程分页在播到末尾时补全。
            default -> "已加载全部";
        };
        PlayerWindow.setText("search-more-hint", hint);
    }

    // ---------------------------------------------------------------- 播放

    private static void playSong(SongInfo song) {
        List<SongInfo> source = currentSongs();
        int index = source.indexOf(song);
        if (index < 0) {
            restoreSelection();
            return;
        }
        if (PlayerWindow.clickedLike(song, songList, index)) {
            PlayerWindow.toggleLike(song);
            restoreSelection();
            return;
        }
        PlaylistInfo sourcePlaylist = detail == Detail.PLAYLIST ? viewingPlaylist : null;
        if (PlayerWindow.clickedMore(song, songList, index)) {
            var ui = PlayerWindow.uiRoot();
            if (ui != null) {
                PlayerWindow.openSongMenu(ui.mouseX(), ui.mouseY(), song, sourcePlaylist);
            }
            restoreSelection();
            return;
        }
        if (MusicRoomPanel.isMember() && !MusicRoomPanel.isMyRoomHost()) {
            Toast.show("房间内请使用房间歌曲列表播放");
            restoreSelection();
            return;
        }
        Boolean playable = com.nana.musicplayer.music.PlayableCache.get(song.mid());
        if (Boolean.FALSE.equals(playable)) {
            Toast.show("这首歌暂时无法播放");
            restoreSelection();
            return;
        }
        if (song.vipOnly() && !PlayerWindow.loggedIn()) {
            Toast.show("需要VIP哦");
            restoreSelection();
            return;
        }
        if (detail == Detail.NONE) {
            // 搜索直接结果：不替换当前队列，将歌曲插到当前播放项之后并立即播放。
            MusicLibrary.get().controller().insertAfterCurrent(song, true);
            PlayerWindow.clearListSelections();
            return;
        }
        String queueId = switch (detail) {
            case PLAYLIST -> viewingPlaylist == null ? null : viewingPlaylist.id();
            case ALBUM -> viewingAlbum == null ? null : viewingAlbum.mid();
            case SINGER -> viewingSinger == null ? null : viewingSinger.mid();
            default -> null;
        };
        String queueName = switch (detail) {
            case PLAYLIST -> viewingPlaylist == null ? null : viewingPlaylist.name();
            case ALBUM -> viewingAlbum == null ? null : viewingAlbum.name();
            case SINGER -> viewingSinger == null ? null : viewingSinger.name();
            default -> null;
        };
        if (queueId != null) {
            // 歌单 / 专辑 / 歌手歌曲：以整张列表作为播放队列，并记录远程分页来源。
            var controller = MusicLibrary.get().controller();
            controller.setQueue(queueId, queueName, source);
            controller.setQueuePageSource(queuePageSource());
            controller.playAt(index);
            return;
        }
        MusicLibrary.get().controller().playSingle(song);
        PlayerWindow.clearListSelections();
    }

    /**
     * 当前详情队列的远程分页信息。
     * 搜索歌单/专辑当前没有排序切换（按接口原始顺序），歌手会记录点击播放时的「最热/最新」。
     */
    private static QueuePageSource queuePageSource() {
        return switch (detail) {
            case PLAYLIST -> {
                if (viewingPlaylist == null) {
                    yield null;
                }
                int loaded = viewingPlaylistSongs.size();
                int nextPage = (loaded + PLAYLIST_PAGE_SIZE - 1) / PLAYLIST_PAGE_SIZE + 1;
                boolean exhausted = loaded == 0
                        || (viewingPlaylist.songCount() > 0
                        ? loaded >= viewingPlaylist.songCount()
                        : loaded % PLAYLIST_PAGE_SIZE != 0);
                yield new QueuePageSource(QueuePageSource.Kind.PLAYLIST,
                        viewingPlaylist.detailIdOrId(), 0, PLAYLIST_PAGE_SIZE,
                        nextPage, exhausted);
            }
            case ALBUM -> {
                if (viewingAlbum == null) {
                    yield null;
                }
                int loaded = viewingAlbumSongs.size();
                int nextPage = (loaded + ALBUM_PAGE_SIZE - 1) / ALBUM_PAGE_SIZE + 1;
                boolean exhausted = loaded == 0 || loaded % ALBUM_PAGE_SIZE != 0;
                yield new QueuePageSource(QueuePageSource.Kind.ALBUM,
                        viewingAlbum.mid(), 0, ALBUM_PAGE_SIZE, nextPage, exhausted);
            }
            case SINGER -> {
                if (viewingSinger == null) {
                    yield null;
                }
                int loadedPage = sortOrder == 1 ? singerPageHot : singerPageNew;
                boolean exhausted = sortOrder == 1 ? singerExhaustedHot : singerExhaustedNew;
                yield new QueuePageSource(QueuePageSource.Kind.SINGER,
                        viewingSinger.mid(), sortOrder, SINGER_PAGE_SIZE,
                        loadedPage + 1, exhausted);
            }
            default -> null;
        };
    }

    // ---------------------------------------------------------------- 列表构建

    /** 创建各列表（每棵树只创建一次），复用主界面的行绘制与行高。 */
    static void ensure() {
        ensureTabHighlight();
        ensurePlaylistList();
        ensureAlbumList();
        ensureSingerList();
        ensureSongList();
        updateTabStyles();
        updateTitle();
    }

    private static void ensureTabHighlight() {
        if (tabHighlight != null) {
            return;
        }
        UiElement tabs = PlayerWindow.find("search-tabs");
        UiElement t0 = PlayerWindow.find("search-tab-playlist");
        UiElement t1 = PlayerWindow.find("search-tab-album");
        UiElement t2 = PlayerWindow.find("search-tab-singer");
        if (tabs == null || t0 == null || t1 == null || t2 == null) {
            return;
        }
        tabHighlight = new TabHighlight(tabs, List.of(t0, t1, t2), () -> SEARCH_TAB.peek());
        tabHighlight.absolute(0f, 0f);
        tabHighlight.width(Dim.FILL);
        tabHighlight.height(Dim.FILL);
        tabs.addChild(0, tabHighlight);
    }

    private static void ensurePlaylistList() {
        UiElement host = PlayerWindow.find("search-playlist-host");
        if (host == null || playlistList != null) {
            return;
        }
        playlistList = new VirtualList<>(PlayerWindow.PLAYLIST_ROW_HEIGHT,
                PlayerWindow::paintPlaylistRow);
        playlistList.width(Dim.FILL);
        playlistList.height(Dim.FILL);
        playlistList.grow(1f);
        playlistList.zebra(false);
        playlistList.onActivate(SearchPanel::openPlaylist);
        playlistList.activateOnClick(true);
        playlistList.rowChrome(false);
        playlistList.emptyText("搜索歌单");
        playlistList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f)
                // 主题默认是 Insets.all(3)：搜索列表上下贴边，左右保留 3px。
                .set(Styles.PADDING, Insets.of(0f, 3f)));
        playlistList.items(playlistResults);
        host.addChild(playlistList);

        playlistHighlight = new PlaylistSelectionHighlight(playlistList);
        playlistHighlight.absolute(0f, 0f);
        playlistHighlight.width(Dim.FILL);
        playlistHighlight.height(Dim.FILL);
        playlistHighlight.index(-1);
        host.addChild(0, playlistHighlight);

        if (detail == Detail.PLAYLIST && viewingPlaylist != null) {
            selectLeft(playlistList, playlistHighlight, indexOfPlaylist(viewingPlaylist));
        }
        // select() 内部会把选中行滚到可见；之后再覆盖回上次退出时的滚动位置。
        if (rememberedPlaylistScroll > 0f) {
            playlistList.scrollTo(rememberedPlaylistScroll, false);
        }
    }

    private static void ensureAlbumList() {
        UiElement host = PlayerWindow.find("search-album-host");
        if (host == null || albumList != null) {
            return;
        }
        albumList = new VirtualList<>(PlayerWindow.PLAYLIST_ROW_HEIGHT,
                SearchPanel::paintAlbumRow);
        albumList.width(Dim.FILL);
        albumList.height(Dim.FILL);
        albumList.grow(1f);
        albumList.zebra(false);
        albumList.onActivate(SearchPanel::openAlbum);
        albumList.activateOnClick(true);
        albumList.rowChrome(false);
        albumList.emptyText("搜索专辑");
        albumList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f)
                .set(Styles.PADDING, Insets.of(0f, 3f)));
        albumList.items(albumResults);
        host.addChild(albumList);

        albumHighlight = new PlaylistSelectionHighlight(albumList);
        albumHighlight.absolute(0f, 0f);
        albumHighlight.width(Dim.FILL);
        albumHighlight.height(Dim.FILL);
        albumHighlight.index(-1);
        host.addChild(0, albumHighlight);

        if (detail == Detail.ALBUM && viewingAlbum != null) {
            selectLeft(albumList, albumHighlight, indexOfAlbum(viewingAlbum));
        }
        // select() 内部会把选中行滚到可见；之后再覆盖回上次退出时的滚动位置。
        if (rememberedAlbumScroll > 0f) {
            albumList.scrollTo(rememberedAlbumScroll, false);
        }
    }

    private static void ensureSingerList() {
        UiElement host = PlayerWindow.find("search-singer-host");
        if (host == null || singerList != null) {
            return;
        }
        singerList = new VirtualList<>(PlayerWindow.PLAYLIST_ROW_HEIGHT,
                SearchPanel::paintSingerRow);
        singerList.width(Dim.FILL);
        singerList.height(Dim.FILL);
        singerList.grow(1f);
        singerList.zebra(false);
        singerList.onActivate(SearchPanel::openSinger);
        singerList.activateOnClick(true);
        singerList.rowChrome(false);
        singerList.emptyText("搜索歌手");
        singerList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f)
                .set(Styles.PADDING, Insets.of(0f, 3f)));
        singerList.items(singerResults);
        host.addChild(singerList);

        singerHighlight = new PlaylistSelectionHighlight(singerList);
        singerHighlight.absolute(0f, 0f);
        singerHighlight.width(Dim.FILL);
        singerHighlight.height(Dim.FILL);
        singerHighlight.index(-1);
        host.addChild(0, singerHighlight);

        if (detail == Detail.SINGER && viewingSinger != null) {
            selectLeft(singerList, singerHighlight, indexOfSinger(viewingSinger));
        }
        // select() 内部会把选中行滚到可见；之后再覆盖回上次退出时的滚动位置。
        if (rememberedSingerScroll > 0f) {
            singerList.scrollTo(rememberedSingerScroll, false);
        }
    }

    private static void ensureSongList() {
        UiElement host = PlayerWindow.find("search-song-host");
        if (host == null || songList != null) {
            return;
        }
        songList = new VirtualList<>(PlayerWindow.SONG_ROW_HEIGHT,
                PlayerWindow::paintSongRow);
        songList.width(Dim.FILL);
        songList.height(Dim.FILL);
        songList.grow(1f);
        songList.zebra(false);
        songList.onActivate(SearchPanel::playSong);
        songList.activateOnClick(true);
        songList.rowChrome(false);
        songList.emptyText("输入关键词后点击搜索");
        songList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f));
        songList.items(currentSongs());
        host.addChild(songList);

        songHighlight = new PlaylistSelectionHighlight(songList);
        songHighlight.absolute(0f, 0f);
        songHighlight.width(Dim.FILL);
        songHighlight.height(Dim.FILL);
        songHighlight.index(-1);
        host.addChild(0, songHighlight);

        if (rememberedSongScroll > 0f) {
            songList.scrollTo(rememberedSongScroll, false);
        }
    }

    /** 专辑行：封面 + 专辑名 + 歌手（无歌手时显示发行日期）。 */
    static void paintAlbumRow(Canvas canvas, AlbumInfo album, int index, float x, float y,
                              float w, float h, VirtualList.RowState row) {
        if (album == null || album.mid().isEmpty()) {
            return;
        }
        if (!row.selected() && row.hovered()) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(6f),
                    Brush.solid(PlayerWindow.ROW_HOVER));
        }
        float cover = 24f;
        float coverX = x + 9f;
        float coverY = y + (h - cover) / 2f;
        PlayerWindow.drawCover(canvas, album.coverUrl(), coverX, coverY, cover);
        TextMetrics metrics = canvas.textMetrics();
        float textX = coverX + cover + 5f;
        String sub = album.artist().isBlank() ? album.publishDate() : album.artist();
        float maxWidth = Math.max(20f, x + w - 8f - textX) / PlayerWindow.ROW_FONT;
        float line = metrics.lineHeight() * PlayerWindow.ROW_FONT;
        float small = PlayerWindow.ROW_FONT;
        float block = sub.isEmpty() ? line : line + 1f + metrics.lineHeight() * small;
        float top = y + (h - block) / 2f;
        canvas.save();
        canvas.translate(textX, top);
        canvas.scale(PlayerWindow.ROW_FONT, PlayerWindow.ROW_FONT);
        canvas.drawText(PlayerWindow.fit(metrics, album.name(), maxWidth), 0f, 0f,
                PlayerWindow.TEXT_COLOR, false);
        canvas.restore();
        if (!sub.isEmpty()) {
            canvas.save();
            canvas.translate(textX, top + line + 1f);
            canvas.scale(small, small);
            canvas.drawText(PlayerWindow.fit(metrics, sub, maxWidth), 0f, 0f,
                    PlayerWindow.MUTED_COLOR, false);
            canvas.restore();
        }
    }

    /** 歌手行：头像 + 歌手名 + 歌曲数。 */
    static void paintSingerRow(Canvas canvas, SingerInfo singer, int index, float x, float y,
                               float w, float h, VirtualList.RowState row) {
        if (singer == null || singer.mid().isEmpty()) {
            return;
        }
        if (!row.selected() && row.hovered()) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(6f),
                    Brush.solid(PlayerWindow.ROW_HOVER));
        }
        float cover = 24f;
        float coverX = x + 9f;
        float coverY = y + (h - cover) / 2f;
        PlayerWindow.drawCover(canvas, singer.coverUrl(), coverX, coverY, cover);
        TextMetrics metrics = canvas.textMetrics();
        float textX = coverX + cover + 5f;
        String count = singer.songCount() > 0 ? singer.songCount() + " 首" : "";
        float maxWidth = Math.max(20f, x + w - 8f - textX) / PlayerWindow.ROW_FONT;
        float line = metrics.lineHeight() * PlayerWindow.ROW_FONT;
        float small = PlayerWindow.ROW_FONT;
        float block = count.isEmpty() ? line : line + 1f + metrics.lineHeight() * small;
        float top = y + (h - block) / 2f;
        canvas.save();
        canvas.translate(textX, top);
        canvas.scale(PlayerWindow.ROW_FONT, PlayerWindow.ROW_FONT);
        canvas.drawText(PlayerWindow.fit(metrics, singer.name(), maxWidth), 0f, 0f,
                PlayerWindow.TEXT_COLOR, false);
        canvas.restore();
        if (!count.isEmpty()) {
            canvas.save();
            canvas.translate(textX, top + line + 1f);
            canvas.scale(small, small);
            canvas.drawText(count, 0f, 0f, PlayerWindow.MUTED_COLOR, false);
            canvas.restore();
        }
    }

    private static List<SongInfo> currentSongs() {
        return switch (detail) {
            case PLAYLIST -> viewingPlaylistSongs;
            case ALBUM -> viewingAlbumSongs;
            case SINGER -> viewingSingerSongs;
            default -> songResults;
        };
    }

    /** 歌曲列表实例（供每帧的 like / more 图标 hover 命中测试）。 */
    static VirtualList<SongInfo> listForHover() {
        return songList;
    }

    /** 搜索结果里某个屏幕坐标对应的歌曲（右键菜单用）；不在列表上返回 null。 */
    static SongInfo songAt(float screenX, float screenY) {
        if (!SEARCH_MODE.peek() || songList == null) {
            return null;
        }
        float localX = screenX - songList.screenX();
        float localY = screenY - songList.screenY();
        if (localX < 0f || localX >= songList.width()
                || localY < 0f || localY >= songList.height()) {
            return null;
        }
        List<SongInfo> songs = currentSongs();
        float y = localY - songList.padding().top() + songList.scrollOffset();
        int index = (int) Math.floor(y / songList.rowHeight());
        return index >= 0 && index < songs.size() ? songs.get(index) : null;
    }

    /** 当前详情（歌单）对应的播放列表来源；其他情况为 null。 */
    static PlaylistInfo sourcePlaylist() {
        return detail == Detail.PLAYLIST ? viewingPlaylist : null;
    }

    /** 爱心状态异步就绪后刷新搜索页歌曲列表。 */
    static void refreshLikedMids() {
        if (songList != null) {
            songList.refresh();
        }
    }

    /** 当前展示的歌曲数据（供 hover 命中测试）。 */
    static List<SongInfo> resultsForHover() {
        return currentSongs();
    }

    // ---------------------------------------------------------------- 生命周期

    /** 每帧：滚动加载 + 排序按钮定位；歌曲列表的播放高亮由 {@link #tickHighlight()} 处理。 */
    static void tick() {
        if (!SEARCH_MODE.peek()) {
            return;
        }
        maybeLoadMoreSongs();
        maybeLoadMoreCategories();
        layoutSortButton();
    }

    /** 让排序按钮贴着标题右边缘：绝对定位，不参与标题居中。 */
    private static void layoutSortButton() {
        if (detail != Detail.SINGER) {
            return;
        }
        UiElement head = PlayerWindow.find("search-songs-head");
        UiElement title = PlayerWindow.find("search-songs-title");
        UiElement sort = PlayerWindow.find("search-sort");
        if (head == null || title == null || sort == null || !sort.isVisible()) {
            return;
        }
        float sortHeight = sort.height() > 0f ? sort.height() : 13f;
        // p.left / p.top 相对父的内容区（padding 之后），所以先减掉表头 padding。
        float x = title.screenX() - head.screenX() - head.padding().left()
                + title.width() + 3f;
        float y = title.screenY() - head.screenY() - head.padding().top()
                + (title.height() - sortHeight) / 2f;
        var lp = sort.layoutParams();
        if (Float.isNaN(lp.left) || Math.abs(lp.left - x) > 0.25f
                || Float.isNaN(lp.top) || Math.abs(lp.top - y) > 0.25f) {
            lp.left = x;
            lp.top = y;
            sort.invalidateLayout();
        }
    }

    /** 每帧：同步歌曲列表里最近一次成功播放的行。 */
    static void tickHighlight() {
        if (songHighlight == null || !SEARCH_MODE.peek()) {
            return;
        }
        SongInfo playing = MusicLibrary.get().controller().startedSong();
        List<SongInfo> songs = currentSongs();
        songHighlight.index(playing == null ? -1 : songs.indexOf(playing));
    }

    /** 把搜索结果歌曲列表的选中行恢复到最近一次成功播放的歌曲；没有则清除。 */
    static void restoreSelection() {
        if (songList == null) {
            return;
        }
        SongInfo started = MusicLibrary.get().controller().startedSong();
        List<SongInfo> songs = currentSongs();
        songList.select(started == null ? -1 : songs.indexOf(started));
        songList.refresh();
    }

    /** 在搜索歌曲列表中定位播放中的歌曲；成功返回 true。 */
    static boolean jumpToPlaying() {
        if (!SEARCH_MODE.peek() || songList == null) {
            return false;
        }
        SongInfo current = MusicLibrary.get().controller().startedSong();
        if (current == null) {
            return false;
        }
        List<SongInfo> songs = currentSongs();
        int index = -1;
        for (int i = 0; i < songs.size(); i++) {
            if (songs.get(i).mid().equals(current.mid())) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            return false;
        }
        songList.select(index);
        float rowHeight = songList.rowHeight();
        float target = index * rowHeight - (songList.height() - rowHeight) / 2f;
        songList.scrollTo(Math.max(0f, Math.min(songList.maxScroll(), target)), true);
        PlayerWindow.flashRow(current.mid());
        songList.refresh();
        return true;
    }

    /** 窗口关闭：丢弃列表引用，但保留数据、开关与滚动位置（重开后由 {@link #ensure()} 恢复）。 */
    static void reset() {
        if (songList != null) {
            rememberedSongScroll = songList.scrollOffset();
        }
        if (playlistList != null) {
            rememberedPlaylistScroll = playlistList.scrollOffset();
        }
        if (albumList != null) {
            rememberedAlbumScroll = albumList.scrollOffset();
        }
        if (singerList != null) {
            rememberedSingerScroll = singerList.scrollOffset();
        }
        playlistList = null;
        albumList = null;
        singerList = null;
        songList = null;
        playlistHighlight = null;
        albumHighlight = null;
        singerHighlight = null;
        songHighlight = null;
        tabHighlight = null;
    }
}

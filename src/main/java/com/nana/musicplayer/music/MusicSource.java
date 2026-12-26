package com.nana.musicplayer.music;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 远程音乐提供方的抽象。
 *
 * <p>{@link HttpMusicSource} 是进程内实现：它通过 {@code com.nana.musicplayer.api.QQMusicClient}
 * 直接访问 QQ 音乐的 CGI 接口，不依赖本地 HTTP 或 Python 服务。</p>
 */
public interface MusicSource {

    /** 扫码登录状态，由 {@link #pollLogin()} 返回。 */
    enum LoginState {
        PENDING,
        SCANNED,
        SUCCESS,
        EXPIRED,
        FAILED
    }

    /** 获取用于展示扫码的二维码图片（URL 或 data URI）。 */
    CompletableFuture<String> fetchQrImage();

    /**
     * 强制生成全新的二维码；{@link #fetchQrImage()} 会故意复用仍然有效的二维码
     * （重建界面不应让用户已经扫描过的码失效）。
     */
    default CompletableFuture<String> refreshQrImage() {
        return fetchQrImage();
    }

    /** 轮询登录状态；登录过程中建议每秒调用一次。 */
    CompletableFuture<LoginState> pollLogin();

    /** 加载已登录账号的歌单。 */
    CompletableFuture<java.util.List<PlaylistInfo>> fetchPlaylists();

    /** 已登录账号是否具有 VIP 权益。 */
    CompletableFuture<Boolean> checkVip();

    /** 是否存在有效的账号 cookie。 */
    CompletableFuture<Boolean> checkLoggedIn();

    /** 已登录账号的昵称（未知时为空字符串）。 */
    CompletableFuture<String> fetchNickname();

    /** 使用从浏览器复制的 cookie 登录。 */
    CompletableFuture<Boolean> loginWithCookie(String rawCookie);

    /** 加载“喜欢”歌单（201 / 用户 dissid）。 */
    CompletableFuture<List<SongInfo>> fetchLikeSongs();

    /** 使用保存的 refresh token 续期已存储的 musickey。 */
    CompletableFuture<Boolean> refreshLogin();

    /** 存储的音乐 cookie 是否仍然有效（必要时会顺带刷新）。 */
    CompletableFuture<Boolean> checkLoginValid();

    /** 按关键字搜索歌曲。 */
    CompletableFuture<java.util.List<SongInfo>> fetchSearch(String keyword);

    /** 按关键字搜索歌曲，页码从 1 开始。 */
    CompletableFuture<java.util.List<SongInfo>> fetchSearch(String keyword, int pageNo);

    /** 按关键字搜索歌单（页码从 1 开始）；接口不可用时返回空列表。 */
    default CompletableFuture<java.util.List<PlaylistInfo>> fetchSearchPlaylists(String keyword, int pageNo) {
        return CompletableFuture.completedFuture(java.util.List.of());
    }

    /** 按关键字搜索专辑（页码从 1 开始）；接口不可用时返回空列表。 */
    default CompletableFuture<java.util.List<AlbumInfo>> fetchSearchAlbums(String keyword, int pageNo) {
        return CompletableFuture.completedFuture(java.util.List.of());
    }

    /** 按关键字搜索歌手（页码从 1 开始）；接口不可用时返回空列表。 */
    default CompletableFuture<java.util.List<SingerInfo>> fetchSearchSingers(String keyword, int pageNo) {
        return CompletableFuture.completedFuture(java.util.List.of());
    }

    /** 按专辑 MID 加载专辑歌曲（页码从 1 开始）；接口不可用时返回空列表。 */
    default CompletableFuture<java.util.List<SongInfo>> fetchAlbumSongs(String albumMid, int pageNo) {
        return CompletableFuture.completedFuture(java.util.List.of());
    }

    /** 按歌手 MID 加载歌手歌曲（页码从 1 开始）；接口不可用时返回空列表。 */
    default CompletableFuture<java.util.List<SongInfo>> fetchSingerSongs(String singerMid, int pageNo) {
        return fetchSingerSongs(singerMid, pageNo, 1);
    }

    /** 按指定排序加载歌手歌曲（1 = 最热，0 = 最新）。 */
    default CompletableFuture<java.util.List<SongInfo>> fetchSingerSongs(String singerMid, int pageNo, int order) {
        return CompletableFuture.completedFuture(java.util.List.of());
    }

    /** 账号创建的歌单（可编辑，id 为 dirid）。 */
    default CompletableFuture<List<PlaylistInfo>> fetchCreatedPlaylists() {
        return CompletableFuture.completedFuture(List.of());
    }

    /** 从账号自己的歌单中移除歌曲。 */
    default CompletableFuture<Boolean> delSongFromPlaylist(String songMid, int dirid) {
        return CompletableFuture.completedFuture(false);
    }

    /** 向账号自己的歌单添加歌曲。 */
    default CompletableFuture<Boolean> addSongToPlaylist(String songMid, int dirid) {
        return CompletableFuture.completedFuture(false);
    }

    /** 今日 30 首推荐歌曲（不可用时返回空列表）。 */
    default CompletableFuture<List<SongInfo>> fetchDailySongs() {
        return CompletableFuture.completedFuture(List.of());
    }

    /** 已登录账号的 VIP 等级："svip"、"star"、"vip" 或 ""（无）。 */
    default CompletableFuture<String> checkVipKind() {
        return CompletableFuture.completedFuture("");
    }

    /** 将歌曲加入账号的“喜欢”列表（尽力而为）。 */
    default CompletableFuture<Boolean> likeSong(String songMid) {
        return CompletableFuture.completedFuture(false);
    }

    /** 将歌曲从账号的“喜欢”列表中移除（尽力而为）。 */
    default CompletableFuture<Boolean> unlikeSong(String songMid) {
        return CompletableFuture.completedFuture(false);
    }

    /** 发现页的推荐歌曲（不可用时返回空列表）。 */
    default CompletableFuture<java.util.List<SongInfo>> fetchGuessRecommend() {
        return CompletableFuture.completedFuture(java.util.List.of());
    }

    /** 加载歌单中的歌曲。 */
    CompletableFuture<java.util.List<SongInfo>> fetchSongs(String playlistId);

    /** 按 disstid 加载任意公开歌单（例如 211111 = "百万收藏"）。 */
    CompletableFuture<java.util.List<SongInfo>> fetchPlaylistSongs(String disstid);

    /** 加载公开歌单的一页（每页 500 首，页码从 1 开始），用于队列续载。 */
    default CompletableFuture<java.util.List<SongInfo>> fetchPlaylistSongsPage(String disstid, int pageNo) {
        return CompletableFuture.completedFuture(java.util.List.of());
    }

    /** 解析单曲的播放/下载 URL。 */
    CompletableFuture<String> fetchSongUrl(String songMid);

    /** 按指定音质类型解析播放 URL（128 / 320 / flac）。 */
    CompletableFuture<String> fetchSongUrl(String songMid, String type);

    /** 歌曲在指定音质下是否存在可播放链接。 */
    CompletableFuture<Boolean> probePlayable(String songMid, String type);

    /** 下载歌曲的逐字（QRC）歌词文本；不可用时为空字符串。 */
    CompletableFuture<String> fetchLyricQrc(String songMid);

    /** 下载歌曲的翻译歌词（LRC）；没有翻译时为空字符串。 */
    default CompletableFuture<String> fetchLyricTrans(String songMid) {
        return CompletableFuture.completedFuture("");
    }
}

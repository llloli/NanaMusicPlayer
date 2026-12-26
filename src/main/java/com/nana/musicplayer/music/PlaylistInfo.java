package com.nana.musicplayer.music;

/**
 * A remote playlist (e.g. "我喜欢的音乐" or a user-created playlist).
 *
 * @param id       歌单 id；对于账号自建歌单这是 {@code dirid}（增删歌曲用）
 * @param name     歌单名
 * @param subtitle 副标题/简介
 * @param songCount 歌曲数量
 * @param coverUrl 封面地址
 * @param detailId 加载歌曲详情用的 id（自建歌单是 {@code disstid}，与 {@code dirid} 不同）；
 *                 为空时回退用 {@code id}
 */
public record PlaylistInfo(
        String id,
        String name,
        String subtitle,
        int songCount,
        String coverUrl,
        String detailId
) {
    /** 兼容旧构造：详情 id 与 id 相同（搜索/收藏歌单、内置歌单）。 */
    public PlaylistInfo(String id, String name, String subtitle, int songCount, String coverUrl) {
        this(id, name, subtitle, songCount, coverUrl, id);
    }

    /** 加载歌曲详情应该用的 id。 */
    public String detailIdOrId() {
        return detailId == null || detailId.isBlank() ? id : detailId;
    }
}

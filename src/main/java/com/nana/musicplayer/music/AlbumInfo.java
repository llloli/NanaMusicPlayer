package com.nana.musicplayer.music;

/**
 * 搜索结果中的专辑（QQ 音乐专辑摘要）。
 *
 * @param mid         专辑 MID，用于请求专辑歌曲
 * @param name        专辑名
 * @param artist      歌手（多个用 " / " 连接）
 * @param coverUrl    封面地址
 * @param publishDate 发行日期（YYYY-MM-DD，可能为空）
 */
public record AlbumInfo(
        String mid,
        String name,
        String artist,
        String coverUrl,
        String publishDate
) {
}

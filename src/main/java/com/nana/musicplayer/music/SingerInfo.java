package com.nana.musicplayer.music;

/**
 * 搜索结果中的歌手（QQ 音乐歌手摘要）。
 *
 * @param mid       歌手 MID，用于请求歌手歌曲
 * @param name      歌手名
 * @param coverUrl  头像地址
 * @param songCount 歌曲数量（接口未返回时为 0）
 */
public record SingerInfo(
        String mid,
        String name,
        String coverUrl,
        int songCount
) {
}

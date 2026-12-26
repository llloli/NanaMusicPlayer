package com.nana.musicplayer.music;

/**
 * 缓存的歌曲元数据，不依赖任何远程提供方。
 */
public record SongInfo(
        String mid,
        String title,
        String artist,
        String album,
        int durationSeconds,
        String coverUrl,
        boolean vipOnly
) {
    public String durationText() {
        return String.format("%d:%02d", durationSeconds / 60, durationSeconds % 60);
    }
}

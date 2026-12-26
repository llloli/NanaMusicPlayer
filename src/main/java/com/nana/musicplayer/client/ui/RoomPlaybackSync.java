package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.music.MusicLibrary;
import com.nana.musicplayer.network.Payloads;

/**
 * 执行来自当前房间其他成员的播放指令。
 *
 * <p>发送方已经解析好音频 URL，本地播放器直接跟随播放。</p>
 */
final class RoomPlaybackSync {
    /** 正在由远端 PLAY 启动的歌曲 mid；按 mid 消费，下载失败时不会误伤之后播放的其他歌曲。 */
    private static final java.util.concurrent.atomic.AtomicReference<String> APPLYING_MID =
            new java.util.concurrent.atomic.AtomicReference<>();

    private RoomPlaybackSync() {
    }

    /** 取消/失败后清掉待消费标记，避免之后同 mid 的本地播放被误判为远端回放。 */
    static void clearApplying() {
        APPLYING_MID.set(null);
    }

    /** 对应的远端 PLAY 成功应用后消费一次，避免播放成功回调再次广播。 */
    static boolean consumeApplying(com.nana.musicplayer.music.SongInfo song) {
        if (song == null) {
            return false;
        }
        String expected = APPLYING_MID.get();
        if (expected != null && expected.equals(song.mid())) {
            return APPLYING_MID.compareAndSet(expected, null);
        }
        return false;
    }

    static void apply(Payloads.RoomPlaybackEvent event) {
        if (event == null || !java.util.Objects.equals(event.roomId(), MusicRoomPanel.myRoomId())) {
            return;
        }
        var library = MusicLibrary.get();
        var player = library.player();
        switch (event.action()) {
            case PLAY -> {
                if (event.url() == null || event.url().isBlank()) {
                    return;
                }
                var song = new com.nana.musicplayer.music.SongInfo(event.mid(), event.title(),
                        event.artist(), event.album(), event.durationSeconds(), event.cover(),
                        event.vipOnly());
                APPLYING_MID.set(song.mid());
                library.playRemote(song, event.url(), event.positionMs());
            }
            case PAUSE -> player.pause();
            case RESUME -> player.resume();
            case SEEK -> player.seek(event.positionMs() / 1000f);
            case STOP -> {
                library.cancelPendingPlayback();
                player.stop();
            }
            // NEXT / PREV 之后发送方还会发来 PLAY：本地无需处理。
            case NEXT, PREV -> {
            }
        }
    }
}

package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.music.MusicLibrary;
import com.nana.musicplayer.music.SongInfo;
import com.nana.musicplayer.network.Payloads;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 向房间内其他成员发送“一起听”播放指令。
 *
 * <p>只有所在房间中且具备对应权限的成员才会实际发送；其他情况一律不执行任何操作，
 * 不会影响单人播放体验。</p>
 */
final class RoomBroadcaster {
    private RoomBroadcaster() {
    }

    /** 上一次广播的歌曲 mid；与播放代次一起用于去重。 */
    private static String lastBroadcastMid;
    /** 上一次广播的播放代次；同一首歌被用户重新点击或单曲循环时会变化。 */
    private static long lastBroadcastGeneration = -1L;

    /** 切换房间/重新进房时清掉去重记录，允许再次播放同一首歌时重新同步。 */
    static void reset() {
        lastBroadcastMid = null;
        lastBroadcastGeneration = -1L;
    }

    static void track(SongInfo song, long positionMs) {
        if (song == null || !canSend(Payloads.PlaybackAction.PLAY)) {
            return;
        }
        var library = MusicLibrary.get();
        var controller = library.controller();
        var roomId = MusicRoomPanel.myRoomId();
        if (roomId == null) {
            return;
        }
        long generation = controller.playbackGeneration();
        if (song.mid().equals(lastBroadcastMid) && generation == lastBroadcastGeneration) {
            return;   // 同一次播放的重复回调不重发，避免把其他人的进度拉回 0:00
        }
        lastBroadcastMid = song.mid();
        lastBroadcastGeneration = generation;
        String cached = song.mid().equals(currentMid(library)) ? library.lastAudioUrl() : null;
        if (cached != null && !cached.isBlank()) {
            send(Payloads.PlaybackAction.PLAY, song, cached, positionMs);
            return;
        }
        library.fetchUrlFor(song).thenAccept(url -> {
            if (url != null && !url.isBlank()) {
                // URL 解析在异步线程完成；发到当前房间前回到客户端线程，并确认房间和播放没有变。
                net.minecraft.client.Minecraft.getInstance().execute(() -> {
                    if (!canSend(Payloads.PlaybackAction.PLAY)
                            || !roomId.equals(MusicRoomPanel.myRoomId())
                            || controller.playbackGeneration() != generation
                            || !song.mid().equals(currentMid(library))) {
                        return;
                    }
                    send(Payloads.PlaybackAction.PLAY, song, url, positionMs);
                });
            }
        });
    }

    static void pause() {
        simple(Payloads.PlaybackAction.PAUSE, currentPositionMs());
    }

    static void resume() {
        simple(Payloads.PlaybackAction.RESUME, currentPositionMs());
    }

    static void stop() {
        simple(Payloads.PlaybackAction.STOP, currentPositionMs());
    }

    private static long currentPositionMs() {
        return Math.max(0L, Math.round(MusicLibrary.get().player().position() * 1000f));
    }

    static void seek(long positionMs) {
        simple(Payloads.PlaybackAction.SEEK, positionMs);
    }

    // ------------------------------------------------------------------ 辅助方法

    private static String currentMid(MusicLibrary library) {
        var current = library.controller().currentSong();
        return current == null ? null : current.mid();
    }

    private static boolean canSend(Payloads.PlaybackAction action) {
        return MusicRoomPanel.isMember() && MusicRoomPanel.myRoomId() != null
                && MusicRoomPanel.can(action);
    }

    private static void simple(Payloads.PlaybackAction action) {
        simple(action, 0L);
    }

    private static void simple(Payloads.PlaybackAction action, long positionMs) {
        if (!canSend(action)) {
            return;
        }
        SongInfo song = MusicLibrary.get().controller().currentSong();
        if (song == null) {
            return;
        }
        send(action, song, "", positionMs);
    }

    private static void send(Payloads.PlaybackAction action, SongInfo song, String url,
                             long positionMs) {
        var roomId = MusicRoomPanel.myRoomId();
        if (roomId == null) {
            return;
        }
        PacketDistributor.sendToServer(new Payloads.RoomPlayback(roomId, "", action, song.mid(),
                song.title(), song.artist(), song.album(), song.coverUrl(), song.durationSeconds(),
                url, positionMs, song.vipOnly()));
    }
}

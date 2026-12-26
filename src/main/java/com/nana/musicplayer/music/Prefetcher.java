package com.nana.musicplayer.music;

import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.config.MusicPlayerConfig;

/**
 * 无缝播放：在当前歌曲结束前不久下载下一首。
 *
 * <p>预加载阈值取决于配置的音质（无损文件远大于 128k 文件）：RQ 提前 3 秒、HQ 提前 5 秒、
 * SQ 提前 15 秒。文件存入普通歌曲缓存，因此下一首可直接从磁盘开始播放，无需等待加载。</p>
 *
 * <p>这项机制与缓存清理不冲突：{@code CacheManager.onPlayed} 在歌曲开始播放时运行，
 * {@code none} 模式下只保留当前曲目，所以上一首会在下一首真正开始播放后才被删除，
 * 此时预加载文件正好成为当前播放文件。</p>
 */
public final class Prefetcher {

    /** 上次排队预加载曲目的 mid（避免重复请求）。 */
    private static String lastQueued = "";

    private Prefetcher() {
    }

    /** 每个客户端 tick 调用。 */
    public static void tick() {
        if (!MusicPlayerConfig.preloadEnabled()) {
            return;
        }
        var library = MusicLibrary.get();
        var player = library.player();
        var controller = library.controller();
        if (!player.isPlaying()) {
            lastQueued = "";
            return;
        }
        SongInfo current = controller.currentSong();
        if (current == null) {
            return;
        }
        float duration = player.duration() > 0 ? player.duration() : current.durationSeconds();
        if (duration <= 0f) {
            return;
        }
        float remaining = duration - player.position();
        int threshold = switch (MusicPlayerConfig.qualityStreamType()) {
            case "flac" -> 15;
            case "320" -> 5;
            default -> 3;
        };
        if (remaining < 0f || remaining > threshold) {
            return;
        }
        SongInfo next = controller.peekNext();
        if (next == null || next.mid().equals(current.mid())) {
            return;
        }
        if (next.mid().equals(lastQueued)) {
            return;
        }
        if (library.isCached(next.mid())) {
            lastQueued = next.mid();
            return;
        }
        lastQueued = next.mid();
        String type = MusicPlayerConfig.qualityStreamType();
        String extension = "flac".equals(type) ? "flac" : "mp3";
        String cacheName = next.mid() + "_" + type;
        NanaMusicPlayer.LOGGER.info("[music] preloading next in {}s: {} ({})",
                Math.round(remaining), next.title(), type);
        library.source().fetchSongUrl(next.mid(), type)
                .thenCompose(url -> AudioDownloader.downloadIfMissing(url,
                        MusicCache.songFile(cacheName, extension)))
                .whenComplete((path, error) -> {
                    if (error != null) {
                        // 允许在下一个 tick 重试。
                        lastQueued = "";
                        NanaMusicPlayer.LOGGER.info("[music] preload failed for {}: {}",
                                next.mid(), error.getMessage());
                        PlaybackDiagnostics.record("preload", next.mid(), "fail",
                                String.valueOf(error.getMessage()));
                    } else {
                        NanaMusicPlayer.LOGGER.info("[music] preloaded next: {}", next.title());
                    }
                });
    }
}

package com.nana.musicplayer.music;

import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.config.MusicPlayerConfig;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 执行“歌曲缓存大小”设置。
 *
 * <ul>
 *   <li>{@code none}：每首歌开始播放后，删除除当前文件外的所有文件，只保留正在播放的曲目，
 *       使单曲循环不会重复下载。</li>
 *   <li>{@code 1G/2G/5G}：每 10 秒静默测量缓存目录大小，删除最旧的文件直到符合上限
 *       （跳过当前正在播放的文件）。</li>
 * </ul>
 */
public final class CacheManager {
    private static final long CHECK_INTERVAL_MS = 10L * 1000L;   // 10 秒
    private static long lastCheck;

    private CacheManager() {
    }

    /** 每当歌曲开始播放时调用。 */
    public static void onPlayed(String mid) {
        if (!"none".equalsIgnoreCase(MusicPlayerConfig.cacheLimit())) {
            return;
        }
        try {
            Path dir = MusicCache.cacheDir();
            if (!Files.isDirectory(dir)) {
                return;
            }
            try (var stream = Files.list(dir)) {
                for (Path file : stream.toList()) {
                    if (!Files.isRegularFile(file)) {
                        continue;
                    }
                    String name = file.getFileName().toString();
                    // 文件名为 "<mid>_<quality>.<ext>"：只保留正在播放的歌曲。
                    if (mid != null && name.startsWith(mid + "_")) {
                        continue;
                    }
                    Files.deleteIfExists(file);
                }
            }
            // 缓存文件有变动：立即刷新“已缓存”标记。
            SongCacheIndex.invalidate();
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to trim cache (none mode)", e);
        }
    }

    /** 每个客户端 tick 调用；按 10 秒间隔执行缓存大小检查。 */
    public static void tick() {
        long now = System.currentTimeMillis();
        if (lastCheck == 0) {
            lastCheck = now;
            return;
        }
        if (now - lastCheck < CHECK_INTERVAL_MS) {
            return;
        }
        lastCheck = now;
        // 文件遍历放到工作线程执行，避免卡住渲染线程。
        String playing = currentMid();
        java.util.concurrent.CompletableFuture.runAsync(() -> checkLimit(playing));
    }

    /** 删除最旧的缓存歌曲，直到目录大小符合配置的上限。 */
    private static void checkLimit(String playing) {
        long limit = limitBytes(MusicPlayerConfig.cacheLimit());
        if (limit <= 0) {
            return;   // "none" 在每次播放时处理，不按大小处理
        }
        Path dir = MusicCache.cacheDir();
        if (!Files.isDirectory(dir)) {
            return;
        }
        try {
            List<Path> files = new ArrayList<>();
            long total = 0L;
            try (var stream = Files.list(dir)) {
                for (Path file : stream.toList()) {
                    if (Files.isRegularFile(file)) {
                        files.add(file);
                        total += Files.size(file);
                    }
                }
            }
            if (total <= limit) {
                return;
            }
            // 超出上限：删除最旧的文件直到符合上限（跳过正在播放的曲目）。
            files.sort(Comparator.comparingLong(CacheManager::modifiedTime));
            int removed = 0;
            for (Path file : files) {
                if (total <= limit) {
                    break;
                }
                if (playing != null && file.getFileName().toString().startsWith(playing + "_")) {
                    continue;   // 绝不删除正在播放的曲目
                }
                long size = Files.size(file);
                if (Files.deleteIfExists(file)) {
                    total -= size;
                    removed++;
                }
            }
            if (removed > 0) {
                // 缓存文件有变动：立即刷新“已缓存”标记。
                SongCacheIndex.invalidate();
            }
            NanaMusicPlayer.LOGGER.info("[music] cache limit {}: removed {} old files",
                    MusicPlayerConfig.cacheLimit(), removed);
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to enforce the cache limit", e);
        }
    }

    /** 播放器当前加载歌曲的 mid（空闲时为 null）。 */
    private static String currentMid() {
        try {
            var song = com.nana.musicplayer.music.MusicLibrary.get().controller().currentSong();
            return song == null ? null : song.mid();
        } catch (Exception e) {
            return null;
        }
    }

    private static long modifiedTime(Path file) {
        try {
            return Files.getLastModifiedTime(file).toMillis();
        } catch (Exception e) {
            return 0L;
        }
    }

    private static long limitBytes(String value) {
        if (value == null) {
            return 0L;
        }
        return switch (value.toUpperCase()) {
            case "1G" -> 1024L * 1024 * 1024;
            case "2G" -> 2L * 1024 * 1024 * 1024;
            case "5G" -> 5L * 1024 * 1024 * 1024;
            default -> 0L;
        };
    }
}

package com.nana.musicplayer.music;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地歌曲缓存索引：记录当前缓存目录里至少存在一份音频文件的歌曲 mid。
 *
 * <p>扫描在后台线程完成，UI 只读内存 Set；未加载完成时返回空集，不会阻塞渲染线程。
 * 完成后通过 {@link #setOnReady(Runnable)} 注册的回调通知列表刷新。</p>
 */
public final class SongCacheIndex {
    private static volatile Set<String> cachedMids;
    private static volatile boolean loading;
    private static volatile int generation;
    private static volatile Runnable onReady;

    private SongCacheIndex() {
    }

    /** 已缓存的歌曲 mid 集合；首次访问触发后台扫描，未完成时返回空集。 */
    public static Set<String> cachedMids() {
        Set<String> cache = cachedMids;
        if (cache != null) {
            return cache;
        }
        ensureLoaded();
        return Set.of();
    }

    public static void setOnReady(Runnable callback) {
        onReady = callback;
    }

    /** 缓存目录可能变了（下载了新歌 / 清空缓存）：立即重新扫描并通知刷新。 */
    public static void invalidate() {
        cachedMids = null;
        generation++;
        ensureLoaded();
    }

    private static void ensureLoaded() {
        if (cachedMids != null || loading) {
            return;
        }
        loading = true;
        int request = generation;
        CompletableFuture.supplyAsync(() -> {
            Set<String> built = ConcurrentHashMap.newKeySet();
            Path dir = MusicCache.cacheDir();
            if (Files.isDirectory(dir)) {
                try (var stream = Files.list(dir)) {
                    for (Path file : stream.toList()) {
                        if (!Files.isRegularFile(file)) {
                            continue;
                        }
                        // 文件名是 "<mid>_<quality>.<ext>"：取最后一个下划线前的部分作为 mid。
                        String name = file.getFileName().toString();
                        int underscore = name.lastIndexOf('_');
                        if (underscore > 0) {
                            built.add(name.substring(0, underscore));
                        }
                    }
                } catch (Exception ignored) {
                    // 扫描失败就当作没有缓存，下次访问会再试
                }
            }
            return built;
        }).thenAccept(built -> {
            loading = false;
            if (request != generation) {
                // 扫描期间缓存又变了：丢掉这份旧结果，按最新状态重扫一次。
                ensureLoaded();
                return;
            }
            cachedMids = built;
            Runnable callback = onReady;
            if (callback != null) {
                callback.run();
            }
        }).exceptionally(error -> {
            loading = false;
            return null;
        });
    }
}

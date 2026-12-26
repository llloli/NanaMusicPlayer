package com.nana.musicplayer.music;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 将歌曲音频下载到本地缓存。
 *
 * <p>所有工作都在专用的守护线程池中执行，渲染线程不会因磁盘/网络 I/O 阻塞。</p>
 */
public final class AudioDownloader {
    private static final ExecutorService EXECUTOR = Executors.newCachedThreadPool(runnable -> {
        var thread = new Thread(runnable, "NanaMusic-Download");
        thread.setDaemon(true);
        // 下载应让位于播放，但优先级高于后台检查。
        thread.setPriority(Thread.NORM_PRIORITY + 2);
        return thread;
    });

    /**
     * HttpClient 的内部回调使用独立线程池，绝不能和阻塞在 CLIENT.send 的下载线程共用同一个固定池，
     * 否则两个并发下载就可能把池占满，导致正在加载的歌曲一直没有完成回调和加载状态。
     */
    private static final ExecutorService HTTP_EXECUTOR = Executors.newCachedThreadPool(runnable -> {
        var thread = new Thread(runnable, "NanaMusic-Http");
        thread.setDaemon(true);
        return thread;
    });

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .executor(HTTP_EXECUTOR)
            .build();

    /** 同一缓存目标同时只允许一个下载；重复点击同一首歌时复用同一个 future。 */
    private static final ConcurrentHashMap<Path, CompletableFuture<Path>> IN_FLIGHT =
            new ConcurrentHashMap<>();

    private AudioDownloader() {
    }

    /**
     * 若 {@code target} 尚未缓存，则将 {@code url} 下载到该路径。
     *
     * @return 本地路径（已缓存或刚下载完成）
     */
    public static CompletableFuture<Path> downloadIfMissing(String url, Path target) {
        if (Files.isRegularFile(target)) {
            return CompletableFuture.completedFuture(target);
        }
        MusicCache.ensureDirs();

        Path key = target.toAbsolutePath().normalize();
        CompletableFuture<Path> existing = IN_FLIGHT.get(key);
        if (existing != null) {
            return existing;
        }
        CompletableFuture<Path> future = new CompletableFuture<>();
        existing = IN_FLIGHT.putIfAbsent(key, future);
        if (existing != null) {
            return existing;
        }
        EXECUTOR.execute(() -> {
            try {
                Path tmp = target.resolveSibling(target.getFileName() + ".part");
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofMinutes(5))
                        .header("User-Agent", "Mozilla/5.0")
                        .GET()
                        .build();
                HttpResponse<InputStream> response = CLIENT.send(request,
                        HttpResponse.BodyHandlers.ofInputStream());
                if (response.statusCode() != 200) {
                    throw new IllegalStateException("Download failed with HTTP " + response.statusCode());
                }
                try (InputStream in = response.body()) {
                    Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                }
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                // 新增缓存文件：立即让“已缓存”小勾刷新。
                SongCacheIndex.invalidate();
                future.complete(target);
            } catch (Throwable error) {
                future.completeExceptionally(new RuntimeException("Failed to download " + url, error));
            } finally {
                IN_FLIGHT.remove(key, future);
            }
        });
        return future;
    }

    public static ExecutorService executor() {
        return EXECUTOR;
    }
}

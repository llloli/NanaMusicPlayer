package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.NanaMusicPlayer;
import io.github.ssbaxys.lumina.render.Images;
import io.github.ssbaxys.lumina.render.TextureRef;
import net.minecraft.client.Minecraft;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 下载专辑 / 歌单封面，并在运行时用 Lumina 的 {@code Images.upload} 上传为动态纹理。
 *
 * <p>下载在守护线程池中进行，纹理上传则切回客户端线程。加载成功的图片按会话缓存，
 * 滚动时不会重复下载同一张图。</p>
 */
public final class CoverLoader {
    /**
     * 会话级封面纹理缓存（缓存键 → 纹理）：预烘焙圆角版本用 URL#圆角比例，
     * 未裁切原图用 URL#raw。
     *
     * <p>刻意不设容量上限，也不逐项释放：绘制路径和 UI 元素仍可能持有 TextureRef，
     * 正在显示的纹理一旦提前释放，封面会变成黑紫缺失纹理。要限制缓存，必须先有可靠的
     * 行 / 元素回收机制并确认不再引用，而不是对纹理管理器做 LRU。</p>
     */
    private static final Map<String, TextureRef> CACHE = new ConcurrentHashMap<>();
    private static final String RAW_SUFFIX = "#raw";
    private static final String KEY_PREFIX = "nanamusicplayer/covers/";
    /** 登录二维码源图只有 111px，先做最近邻放大，避免高 GUI 缩放时被线性采样糊掉。 */
    private static final int QR_UPSCALE_FACTOR = 8;
    private static final int QR_MAX_TEXTURE_SIZE = 1024;

    /** 清空内存中的纹理缓存（清理封面磁盘缓存后调用）。 */
    public static void clearCache() {
        CACHE.clear();
    }
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2, runnable -> {
        var thread = new Thread(runnable, "NanaMusic-Cover");
        thread.setDaemon(true);
        return thread;
    });
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private CoverLoader() {
    }

    private static String textureKey(String cacheKey) {
        return KEY_PREFIX + Integer.toHexString(cacheKey.hashCode());
    }

    /** 已缓存的未裁切圆角（原始方图）封面纹理；未加载时返回 null。 */
    static TextureRef rawTexture(String url) {
        return url == null ? null : CACHE.get(url + RAW_SUFFIX);
    }

    /**
     * 加载未预裁切圆角的封面，圆角在绘制时由 Canvas 的 SDF 遮罩完成。
     * {@code sourceCacheRatio} 只用来复用旧的磁盘原图缓存（文件内容本来就是未裁切的源图）。
     */
    public static void loadRaw(String url, float sourceCacheRatio, Consumer<TextureRef> onReady) {
        if (url == null || url.isEmpty()) {
            return;
        }
        loadNormal(url, url + RAW_SUFFIX, url + "#" + sourceCacheRatio, sourceCacheRatio, false, onReady);
    }

    /** 加载 {@code url} 指向的图片，并在客户端线程把纹理交给回调。 */
    public static void load(String url, Consumer<TextureRef> onReady) {
        load(url, 0.14f, onReady);
    }

    /**
     * 与 {@link #load(String, Consumer)} 相同，但可指定圆角比例；头像使用 {@code 0.5f}
     * 得到圆形。
     */
    public static void load(String url, float cornerRatio, Consumer<TextureRef> onReady) {
        if (url == null || url.isEmpty()) {
            return;
        }
        // 内联 data URI（例如二维码登录图片）：直接在内存中解码，不发起下载。
        if (url.startsWith("data:image/")) {
            String cacheKey = url + "#" + cornerRatio;
            TextureRef cached = CACHE.get(cacheKey);
            if (cached != null) {
                onReady.accept(cached);
                return;
            }
            EXECUTOR.submit(() -> {
                try {
                    int comma = url.indexOf(',');
                    byte[] bytes = java.util.Base64.getDecoder().decode(url.substring(comma + 1));
                    var buffered = javax.imageio.ImageIO.read(new ByteArrayInputStream(bytes));
                    if (buffered == null) {
                        return;
                    }
                    Images.Pixels pixels = toPixels(buffered, cornerRatio, true);
                    Minecraft.getInstance().execute(() -> {
                        TextureRef texture = Images.upload(textureKey(cacheKey), pixels);
                        if (texture == null) {
                            return;
                        }
                        CACHE.put(cacheKey, texture);
                        onReady.accept(texture);
                    });
                } catch (Exception e) {
                    NanaMusicPlayer.LOGGER.warn("[music] inline image decode failed", e);
                }
            });
            return;
        }
        // 圆角比例参与纹理缓存 key：同一张图可以同时有圆角封面和圆形头像两个版本。
        loadNormal(url, url + "#" + cornerRatio, url + "#" + cornerRatio, cornerRatio, true, onReady);
    }

    /**
     * 加载扫码登录二维码。二维码不烘焙圆角，也不交给圆形/圆角 SDF 遮罩；
     * 源图尺寸固定较小，先在后台用最近邻放大，再上传动态纹理，保持二维码模块边缘清晰。
     */
    public static void loadQr(String url, Consumer<TextureRef> onReady) {
        if (url == null || url.isEmpty()) {
            return;
        }
        if (!url.startsWith("data:image/")) {
            NanaMusicPlayer.LOGGER.warn("[music] QR image is not an inline data URL");
            return;
        }
        String cacheKey = url + "#qr";
        TextureRef cached = CACHE.get(cacheKey);
        if (cached != null) {
            onReady.accept(cached);
            return;
        }
        EXECUTOR.submit(() -> {
            try {
                int comma = url.indexOf(',');
                byte[] bytes = java.util.Base64.getDecoder().decode(url.substring(comma + 1));
                var buffered = javax.imageio.ImageIO.read(new ByteArrayInputStream(bytes));
                if (buffered == null) {
                    return;
                }
                int maxSide = Math.max(buffered.getWidth(), buffered.getHeight());
                int factor = Math.max(1, Math.min(QR_UPSCALE_FACTOR,
                        QR_MAX_TEXTURE_SIZE / Math.max(1, maxSide)));
                var upscaled = upscaleNearest(buffered, factor);
                Images.Pixels pixels = toPixels(upscaled, 0f, false);
                Minecraft.getInstance().execute(() -> {
                    TextureRef texture = Images.upload(textureKey(cacheKey), pixels);
                    if (texture == null) {
                        return;
                    }
                    CACHE.put(cacheKey, texture);
                    onReady.accept(texture);
                });
            } catch (Exception e) {
                NanaMusicPlayer.LOGGER.warn("[music] QR image decode failed", e);
            }
        });
    }

    /** 最近邻放大，保持 1-bit 二维码的黑白模块边界。 */
    private static java.awt.image.BufferedImage upscaleNearest(
            java.awt.image.BufferedImage source, int factor) {
        if (factor <= 1) {
            return source;
        }
        int width = source.getWidth();
        int height = source.getHeight();
        java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(
                width * factor, height * factor, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D graphics = out.createGraphics();
        graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        graphics.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                java.awt.RenderingHints.VALUE_ANTIALIAS_OFF);
        graphics.drawImage(source, 0, 0, width * factor, height * factor, null);
        graphics.dispose();
        return out;
    }

    /** 下载或复用磁盘原图字节，并把像素以 {@code cacheKey} 上传为 Lumina 动态纹理（圆角在加载时烘焙或绘制时遮罩）。 */
    private static void loadNormal(String url, String cacheKey, String diskKey, float cornerRatio, boolean round,
                                   Consumer<TextureRef> onReady) {
        TextureRef cached = CACHE.get(cacheKey);
        if (cached != null) {
            onReady.accept(cached);
            return;
        }

        EXECUTOR.submit(() -> {
            try {
                java.nio.file.Path cacheFile = com.nana.musicplayer.music.MusicCache.coverFile(diskKey);
                byte[] bytes;
                if (java.nio.file.Files.isRegularFile(cacheFile)) {
                    bytes = java.nio.file.Files.readAllBytes(cacheFile);
                } else {
                    HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                            .timeout(Duration.ofSeconds(20))
                            .header("User-Agent", "Mozilla/5.0")
                            .GET()
                            .build();
                    HttpResponse<byte[]> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
                    if (response.statusCode() != 200) {
                        return;
                    }
                    bytes = response.body();
                    com.nana.musicplayer.music.MusicCache.ensureDirs();
                    java.nio.file.Files.write(cacheFile, bytes);
                }
                // QQ 封面多为 JPEG，用 ImageIO 解码成 ARGB 像素后再交给 Lumina 上传。
                java.awt.image.BufferedImage buffered = javax.imageio.ImageIO.read(
                        new ByteArrayInputStream(bytes));
                if (buffered == null) {
                    return;
                }
                Images.Pixels pixels = toPixels(buffered, cornerRatio, round);
                Minecraft.getInstance().execute(() -> {
                    TextureRef texture = Images.upload(textureKey(cacheKey), pixels);
                    if (texture == null) {
                        return;
                    }
                    CACHE.put(cacheKey, texture);
                    onReady.accept(texture);
                });
            } catch (Exception e) {
                NanaMusicPlayer.LOGGER.warn("[music] cover download failed: {}", url, e);
            }
        });
    }

    /** 把 BufferedImage 的 ARGB 像素拷贝给 Lumina 动态纹理；{@code round=false} 保留直角图。 */
    private static Images.Pixels toPixels(java.awt.image.BufferedImage buffered, float cornerRatio, boolean round) {
        java.awt.image.BufferedImage processed = round ? roundCorners(buffered, cornerRatio) : buffered;
        int width = processed.getWidth();
        int height = processed.getHeight();
        int[] argb = new int[width * height];
        processed.getRGB(0, 0, width, height, argb, 0, width);
        return new Images.Pixels(width, height, argb);
    }

    /**
     * 按比例裁出圆角，让封面融入所在行，而不是露出 JPEG 的方形边角；半径随尺寸缩放，
     * 32px 和 24px 封面保持一致的圆角观感。
     */
    private static java.awt.image.BufferedImage roundCorners(
            java.awt.image.BufferedImage source, float cornerRatio) {
        int width = source.getWidth();
        int height = source.getHeight();
        float radius = Math.max(2f, width * cornerRatio);

        java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(
                width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D graphics = out.createGraphics();
        graphics.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setClip(new java.awt.geom.RoundRectangle2D.Float(
                0f, 0f, width, height, radius * 2f, radius * 2f));
        graphics.drawImage(source, 0, 0, null);
        graphics.dispose();
        return out;
    }
}

package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.music.CoverColors;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.TextureRef;
import io.github.ssbaxys.lumina.style.Styles;
import net.minecraft.client.Minecraft;

import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 播放器窗口的自定义背景图：加载、按需高斯模糊、位于 UI 下方的背景图层，
 * 以及配套的玻璃卡片样式。
 */
final class BackgroundManager {
    private record BackgroundTexture(TextureRef texture, float aspect, int tailColor) {
    }

    private record PreparedBackground(io.github.ssbaxys.lumina.render.Images.Pixels pixels,
                                      float aspect, int tailColor) {
    }

    private static final Map<String, BackgroundTexture> TEXTURES = new ConcurrentHashMap<>();
    private static String pendingKey;
    private static int generation;
    private static BackgroundLayer layer;
    /** 进度条尾端渐变使用的背景取色；无背景图时为白色。 */
    private static volatile int progressTailColor = 0xFFFFFFFF;

    private BackgroundManager() {
    }

    /** 丢弃所有已缓存的纹理和进行中的请求（模糊值或图片发生变化时调用）。 */
    static void invalidate() {
        TEXTURES.clear();
        pendingKey = null;
        generation++;
    }

    /** 丢弃图层引用（重建后的 UI 树持有新的元素）。 */
    static void reset() {
        layer = null;
    }

    /** 没有背景图或图片缺失：隐藏图层并恢复默认卡片背景。 */
    static void hide() {
        if (layer != null) {
            layer.setVisible(false);
            layer = null;
        }
        applyCardBackground(false, 0f);
    }

    /** 每帧把背景图层与窗口尺寸同步。 */
    static void sync() {
        if (layer == null) {
            return;
        }
        syncBackgroundBounds();
    }

    /** 进度条尾端渐变的右端颜色；没有背景图时固定为白色。 */
    static int progressTailColor() {
        return progressTailColor;
    }

    public static void clearBackground() {
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                java.nio.file.Path dir = com.nana.musicplayer.music.MusicCache.backgroundDir();
                if (java.nio.file.Files.isDirectory(dir)) {
                    try (var stream = java.nio.file.Files.list(dir)) {
                        for (java.nio.file.Path file : stream.toList()) {
                            java.nio.file.Files.deleteIfExists(file);
                        }
                    }
                }
            } catch (Exception error) {
                com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn(
                        "[music] failed to clear background images", error);
            }
            com.nana.musicplayer.config.MusicPlayerConfig.setBackgroundImage("");
            // 没有图片时模糊没有意义：一并重置。
            com.nana.musicplayer.config.MusicPlayerConfig.setBackgroundBlur(0f);
        }).thenRun(() -> Minecraft.getInstance().execute(() -> {
            TEXTURES.clear();
            pendingKey = null;
            generation++;
            if (layer != null) {
                layer.setVisible(false);
                layer = null;
            }
            progressTailColor = 0xFFFFFFFF;
            refreshBackgroundSettings();
            applyCardBackground(false, 0f);
            Toast.show("背景已清除");
        }));
    }

    /** 打开图片选择器，选定后进入背景位置裁切界面。 */
    public static void pickBackground() {
        ImagePickerScreen.open(BackgroundCropOverlay::open);
    }

    /** 按裁切框裁剪所选图片，并设置为窗口背景。 */
    static void applyCroppedBackground(java.nio.file.Path source, int cropX, int cropY,
                                       int cropWidth, int cropHeight) {
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            java.nio.file.Path target = null;
            try {
                var pixels = io.github.ssbaxys.lumina.render.Images.decode(
                        java.nio.file.Files.readAllBytes(source));
                int x = Math.max(0, Math.min(cropX, pixels.width() - 1));
                int y = Math.max(0, Math.min(cropY, pixels.height() - 1));
                int w = Math.max(1, Math.min(cropWidth, pixels.width() - x));
                int h = Math.max(1, Math.min(cropHeight, pixels.height() - y));
                java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                        w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                image.setRGB(0, 0, w, h, pixels.argb(), y * pixels.width() + x,
                        pixels.width());

                java.nio.file.Path dir = com.nana.musicplayer.music.MusicCache.backgroundDir();
                java.nio.file.Files.createDirectories(dir);
                target = dir.resolve("background_" + System.currentTimeMillis() + ".png");
                if (!javax.imageio.ImageIO.write(image, "png", target.toFile())) {
                    throw new java.io.IOException("No PNG writer available");
                }
                return target;
            } catch (Exception error) {
                if (target != null) {
                    try {
                        java.nio.file.Files.deleteIfExists(target);
                    } catch (Exception ignored) {
                        // 仅尽力删除，忽略失败
                    }
                }
                com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn(
                        "[music] failed to crop background image", error);
                return null;
            }
        }).thenAccept(saved -> Minecraft.getInstance().execute(() -> {
            if (saved == null) {
                Toast.show("背景设置失败");
                return;
            }
            com.nana.musicplayer.config.MusicPlayerConfig
                    .setBackgroundImage(saved.toString());
            try (var stream = java.nio.file.Files.list(saved.getParent())) {
                for (java.nio.file.Path old : stream.toList()) {
                    if (old.equals(saved)) {
                        continue;
                    }
                    try {
                        java.nio.file.Files.deleteIfExists(old);
                    } catch (Exception error) {
                        com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn(
                                "[music] failed to delete old background", error);
                    }
                }
            } catch (Exception error) {
                com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn(
                        "[music] failed to list old backgrounds", error);
            }
            TEXTURES.clear();
            pendingKey = null;
            generation++;
            refreshBackgroundSettings();
            refreshCardBackground();
            Toast.show("背景已设置");
        }));
    }

    static void refreshBackgroundSettings() {
        float blur = com.nana.musicplayer.config.MusicPlayerConfig.backgroundBlur();
        PlayerWindow.BACKGROUND_BLUR.set(blur);
        PlayerWindow.setText("backgroundBlur-value", Math.round(blur * 100f) + "%");
    }

    /** 只有纹理可用时才创建并显示背景图层。 */
    public static void refreshCardBackground() {
        String path = com.nana.musicplayer.config.MusicPlayerConfig.backgroundImage();
        float blur = com.nana.musicplayer.config.MusicPlayerConfig.backgroundBlur();
        if (path == null || path.isBlank()
                || !java.nio.file.Files.isRegularFile(java.nio.file.Path.of(path))) {
            hideBackgroundLayer();
            applyCardBackground(false, 0f);
            return;
        }
        var cached = TEXTURES.get(path);
        if (cached != null) {
            showBackgroundLayer(cached);
            applyCardBackground(true, blur);
            return;
        }
        if (path.equals(pendingKey)) {
            return;
        }
        pendingKey = path;
        int requestGeneration = ++generation;
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                byte[] bytes = java.nio.file.Files.readAllBytes(java.nio.file.Path.of(path));
                var source = io.github.ssbaxys.lumina.render.Images.decode(bytes);
                float aspect = source.height() > 0
                        ? source.width() / (float) source.height() : 1f;
                int tailColor = tailColorFor(source);
                var blurred = gaussianBlur(source, blur);
                // 解码、取色和模糊在工作线程完成；纹理上传必须在渲染线程执行。
                return new PreparedBackground(blurred, aspect, tailColor);
            } catch (Exception error) {
                return null;
            }
        }).thenAccept(prepared -> Minecraft.getInstance().execute(() -> {
            pendingKey = null;
            if (requestGeneration != generation || prepared == null) {
                return;
            }
            try {
                TextureRef texture = io.github.ssbaxys.lumina.render.Images.upload(
                        "bg:" + path + "#" + Math.round(blur * 100f), prepared.pixels());
                if (texture == null) {
                    return;
                }
                BackgroundTexture loaded = new BackgroundTexture(texture, prepared.aspect(),
                        prepared.tailColor());
                TEXTURES.put(path, loaded);
                showBackgroundLayer(loaded);
                applyCardBackground(true,
                        com.nana.musicplayer.config.MusicPlayerConfig.backgroundBlur());
            } catch (Exception error) {
                // 上传失败时保留原来的图层和卡片。
            }
        }));
    }

    /** 在窗口和卡片之间添加（或显示）背景图层。 */
    private static void showBackgroundLayer(BackgroundTexture loaded) {
        UiElement window = PlayerWindow.find("window");
        if (window == null) {
            return;
        }
        if (layer == null || layer.parent() != window) {
            layer = new BackgroundLayer(loaded.texture(), loaded.aspect());
            layer.absolute(0f, 0f);
            // 覆盖整个窗口（包括标题栏）；四角由窗口的圆角裁出。
            window.addChild(0, layer);
        } else {
            layer.texture(loaded.texture());
            layer.aspect(loaded.aspect());
        }
        progressTailColor = loaded.tailColor();
        syncBackgroundBounds();
        layer.setVisible(true);
    }

    /** 让背景图铺满整个窗口（位置、尺寸和圆角都与窗口一致）。 */
    private static void syncBackgroundBounds() {
        if (layer == null) {
            return;
        }
        UiElement window = PlayerWindow.find("window");
        UiElement card = PlayerWindow.find("card");
        if (window == null || card == null) {
            return;
        }
        // 图片铺满整个 window；圆角由 BackgroundLayer 的 rounded_texture 着色器完成，
        // 不用 clipRoundRect 的快照遮罩，避免底边被它恢复出一像素背景。
        float left = 0f;
        float top = 0f;
        float width = Math.max(1f, window.width());
        float height = Math.max(1f, window.height());
        var params = layer.layoutParams();
        if (Math.abs(params.left - left) < 0.5f && Math.abs(params.top - top) < 0.5f
                && Math.abs(layer.width() - width) < 0.5f
                && Math.abs(layer.height() - height) < 0.5f) {
            return;
        }
        params.absolute = true;
        params.left = left;
        params.top = top;
        layer.width(Dim.px(width));
        layer.height(Dim.px(height));
        layer.radii(window.computedStyle().get(Styles.RADIUS));
        layer.invalidateLayout();
    }

    /** 取背景图主色并按 50% 提亮，作为进度条尾端渐变的目标色。 */
    private static int tailColorFor(io.github.ssbaxys.lumina.render.Images.Pixels source) {
        try {
            int sw = source.width();
            int sh = source.height();
            if (sw <= 0 || sh <= 0) {
                return 0xFFFFFFFF;
            }
            // 取 64×64 的缩略采样再走封面主色提取，避免在后台线程复制整张 4K 图。
            int tw = Math.min(64, sw);
            int th = Math.min(64, sh);
            int[] sample = new int[tw * th];
            int[] argb = source.argb();
            for (int y = 0; y < th; y++) {
                int sy = Math.min(sh - 1, y * sh / th);
                for (int x = 0; x < tw; x++) {
                    int sx = Math.min(sw - 1, x * sw / tw);
                    sample[y * tw + x] = argb[sy * sw + sx];
                }
            }
            BufferedImage image = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, tw, th, sample, 0, tw);
            int base = 0xFF000000 | CoverColors.forImage(image);
            // 背景取色提高 20% 饱和度，再与白色混合 50% 提亮；直接提高 OKLCH 明度会把
            // 浅色背景截成纯白，导致“背景取色”失去意义。
            base = Color.saturate(base, 0.50f);
            return Color.mix(base, 0xFFFFFFFF, 0.5f) | 0xFF000000;
        } catch (Throwable error) {
            return 0xFFFFFFFF;
        }
    }

    /** 先降采样，再做可分离高斯模糊；使用预乘 alpha，避免出现暗色光晕。 */
    private static io.github.ssbaxys.lumina.render.Images.Pixels gaussianBlur(
            io.github.ssbaxys.lumina.render.Images.Pixels source, float blur) {
        int sw = source.width();
        int sh = source.height();
        int[] src = source.argb();
        if (sw <= 0 || sh <= 0) {
            return source;
        }
        int factor = Math.max(1, Math.min(10, 1 + Math.round(blur * 9f)));
        int w = Math.max(1, sw / factor);
        int h = Math.max(1, Math.round(w * (float) sh / sw));
        int[] small = new int[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = y * factor;
            int y1 = Math.min(sh, y0 + factor);
            for (int x = 0; x < w; x++) {
                int x0 = x * factor;
                int x1 = Math.min(sw, x0 + factor);
                double alpha = 0d;
                double red = 0d;
                double green = 0d;
                double blue = 0d;
                int n = 0;
                for (int sy = y0; sy < y1; sy++) {
                    int row = sy * sw;
                    for (int sx = x0; sx < x1; sx++) {
                        int c = src[row + sx];
                        int a = (c >>> 24) & 0xFF;
                        alpha += a;
                        red += ((c >> 16) & 0xFF) * a;
                        green += ((c >> 8) & 0xFF) * a;
                        blue += (c & 0xFF) * a;
                        n++;
                    }
                }
                int outA = n == 0 ? 0 : (int) Math.round(alpha / n);
                int outR = alpha <= 0d ? 0 : (int) Math.round(red / alpha);
                int outG = alpha <= 0d ? 0 : (int) Math.round(green / alpha);
                int outB = alpha <= 0d ? 0 : (int) Math.round(blue / alpha);
                small[y * w + x] = (outA << 24) | (outR << 16) | (outG << 8) | outB;
            }
        }
        // 从低值就立即开始模糊，避免滑块在低端出现一段无效果的死区。
        float sigma = blur * 8f;
        if (sigma < 0.15f) {
            return new io.github.ssbaxys.lumina.render.Images.Pixels(w, h, small);
        }
        int radius = Math.max(1, (int) Math.ceil(sigma * 3f));
        float[] kernel = new float[radius * 2 + 1];
        float sum = 0f;
        float twoSigmaSq = 2f * sigma * sigma;
        for (int i = -radius; i <= radius; i++) {
            float v = (float) Math.exp(-(i * i) / twoSigmaSq);
            kernel[i + radius] = v;
            sum += v;
        }
        for (int i = 0; i < kernel.length; i++) {
            kernel[i] /= sum;
        }
        int[] horizontal = new int[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                double alpha = 0d;
                double red = 0d;
                double green = 0d;
                double blue = 0d;
                for (int k = -radius; k <= radius; k++) {
                    int sx = Math.max(0, Math.min(w - 1, x + k));
                    int c = small[row + sx];
                    int a = (c >>> 24) & 0xFF;
                    double weight = kernel[k + radius];
                    alpha += a * weight;
                    red += ((c >> 16) & 0xFF) * a * weight;
                    green += ((c >> 8) & 0xFF) * a * weight;
                    blue += (c & 0xFF) * a * weight;
                }
                int outA = (int) Math.round(Math.min(255d, alpha));
                int outR = alpha <= 0d ? 0 : (int) Math.round(red / alpha);
                int outG = alpha <= 0d ? 0 : (int) Math.round(green / alpha);
                int outB = alpha <= 0d ? 0 : (int) Math.round(blue / alpha);
                horizontal[row + x] = (outA << 24) | (outR << 16) | (outG << 8) | outB;
            }
        }
        int[] vertical = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double alpha = 0d;
                double red = 0d;
                double green = 0d;
                double blue = 0d;
                for (int k = -radius; k <= radius; k++) {
                    int sy = Math.max(0, Math.min(h - 1, y + k));
                    int c = horizontal[sy * w + x];
                    int a = (c >>> 24) & 0xFF;
                    double weight = kernel[k + radius];
                    alpha += a * weight;
                    red += ((c >> 16) & 0xFF) * a * weight;
                    green += ((c >> 8) & 0xFF) * a * weight;
                    blue += (c & 0xFF) * a * weight;
                }
                int outA = (int) Math.round(Math.min(255d, alpha));
                int outR = alpha <= 0d ? 0 : (int) Math.round(red / alpha);
                int outG = alpha <= 0d ? 0 : (int) Math.round(green / alpha);
                int outB = alpha <= 0d ? 0 : (int) Math.round(blue / alpha);
                vertical[y * w + x] = (outA << 24) | (outR << 16) | (outG << 8) | outB;
            }
        }
        return new io.github.ssbaxys.lumina.render.Images.Pixels(w, h, vertical);
    }

    private static void hideBackgroundLayer() {
        if (layer != null) {
            layer.setVisible(false);
        }
        progressTailColor = 0xFFFFFFFF;
    }

    /** 卡片变透明（露出背景图层）；有背景图时模糊已经烘焙进图片，卡片和窗口不再做背景模糊。 */
    private static void applyCardBackground(boolean hasImage, float blur) {
        UiElement card = PlayerWindow.find("card");
        UiElement window = PlayerWindow.find("window");
        if (hasImage) {
            // 模糊效果已经包含在图片里：卡片和窗口都改成透明玻璃。
            if (card != null) {
                card.setStyle(card.inlineStyle().toBuilder()
                        .set(Styles.BACKGROUND, Brush.solid(0x00FFFFFF))
                        .set(Styles.BACKDROP_BLUR, 0f)
                        .build());
            }
            if (window != null) {
                window.setStyle(window.inlineStyle().toBuilder()
                        .set(Styles.BACKGROUND, Brush.solid(0x00000000))
                        .set(Styles.BACKDROP_BLUR, 0f)
                        .build());
            }
        } else {
            if (card != null) {
                card.setStyle(card.inlineStyle().toBuilder()
                        .set(Styles.BACKGROUND, Brush.solid(0xBFFFFFFF))
                        .set(Styles.BACKDROP_BLUR, 0f)
                        .build());
            }
            if (window != null) {
                // 构建标记时 CSS 已写入元素样式，直接清空样式会回退到主题值，
                // 所以这里显式恢复 CSS 中的取值。
                window.setStyle(window.inlineStyle().toBuilder()
                        .set(Styles.BACKGROUND, Brush.solid(0xCCFFFFFF))   // rgba(255,255,255,0.8)
                        .set(Styles.BACKDROP_BLUR, 4f)                     // blur(4px)
                        .set(Styles.RADIUS, io.github.ssbaxys.lumina.render.Radii.all(5f))
                        .build());
            }
        }
    }

}

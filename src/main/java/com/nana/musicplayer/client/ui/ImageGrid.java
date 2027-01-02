package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.event.PointerEvent;
import io.github.ssbaxys.lumina.event.UiEvent;
import io.github.ssbaxys.lumina.input.Keys;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.Images;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextMetrics;
import io.github.ssbaxys.lumina.render.TextureRef;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.Widget;

import net.minecraft.client.Minecraft;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 图片选择器使用的缩略图网格。 */
final class ImageGrid extends Widget<ImageGrid> {

    /** 一个可选项：文件夹或图片文件。 */
    record Entry(Path path, boolean directory, String name) {
    }

    interface Listener {
        void onPick(Entry entry);
    }

    private static final float CELL = 56f;
    private static final float GAP = 6f;
    private static final float LABEL = 12f;
    private static final float SMALL_FONT = 0.62f;
    /** 缩略图最长边（纹理像素）；显示尺寸只有 48，不必解码原图分辨率。 */
    private static final int THUMBNAIL = 512;

    static {
        // 与 Lumina 的 Images 保持一致：ImageIO 只当库用，不初始化 AWT 窗口系统。
        if (System.getProperty("java.awt.headless") == null) {
            System.setProperty("java.awt.headless", "true");
        }
    }

    private static final ExecutorService LOADER = Executors.newFixedThreadPool(4, task -> {
        Thread thread = new Thread(task, "nanamusicplayer-image-grid");
        thread.setDaemon(true);
        return thread;
    });

    private List<Entry> entries = new ArrayList<>();
    private final Map<Path, TextureRef> textures = new HashMap<>();
    private final Map<Path, Float> aspects = new HashMap<>();
    private final Set<Path> pending = new HashSet<>();
    private final Set<Path> failed = new HashSet<>();
    private Path selected;
    private Listener listener;

    ImageGrid() {
        super("image-grid");
        setFocusable(false);
    }

    void entries(List<Entry> list) {
        entries = list == null ? new ArrayList<>() : new ArrayList<>(list);
        textures.clear();
        aspects.clear();
        pending.clear();
        failed.clear();
        invalidateLayout();
    }

    void select(Path path) {
        selected = path;
    }

    Path selected() {
        return selected;
    }

    void listener(Listener value) {
        listener = value;
    }

    private int columns() {
        return Math.max(1, (int) Math.floor((width() + GAP) / (CELL + GAP)));
    }

    @Override
    protected void measureContent(float maxWidth, float maxHeight) {
        int cols = Math.max(1, (int) Math.floor((maxWidth + GAP) / (CELL + GAP)));
        int rows = (entries.size() + cols - 1) / cols;
        setContentSize(maxWidth, Math.max(1f, rows * (CELL + LABEL + GAP)));
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        TextMetrics metrics = canvas.textMetrics();
        int accent = style.get(Styles.ACCENT_COLOR);
        if (accent == 0) {
            accent = PlayerWindow.accentColor();
        }
        int text = style.get(Styles.TEXT_COLOR);
        int cols = columns();
        float thumb = CELL - 8f;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            int col = i % cols;
            int row = i / cols;
            float x = col * (CELL + GAP);
            float y = row * (CELL + LABEL + GAP);
            // 只处理滚动区域里真正看得见的格子：不可见条目既不绘制也不触发后台解码，
            // 打开大文件夹时不会一次性把所有图片都加载一遍。
            if (!canvas.isVisible(x, y, CELL, CELL + LABEL)) {
                continue;
            }
            boolean isSelected = entry.path().equals(selected);
            // 白色底格：透明图片的留白看起来像干净的相框。
            canvas.fillRoundRect(x, y, CELL, CELL + LABEL, Radii.all(5f),
                    Brush.solid(isSelected ? Color.withAlpha(accent, 0x45) : 0xFFFFFFFF));
            if (entry.directory()) {
                TextureRef icon = icon("folder-dark");
                if (icon != null) {
                    canvas.drawTexture(icon, x + 4f, y + 4f, thumb, thumb, 0xFFFFFFFF);
                } else {
                    canvas.fillRoundRect(x + 6f, y + 8f, thumb, thumb - 4f, Radii.all(4f),
                            Brush.solid(0xFFE8C56A));
                }
            } else {
                TextureRef texture = texture(entry.path());
                if (texture != null) {
                    float aspect = aspects.getOrDefault(entry.path(), 1f);
                    io.github.ssbaxys.lumina.widget.Image.paint(canvas, texture,
                            x + 4f, y + 4f, thumb, thumb,
                            io.github.ssbaxys.lumina.widget.Image.Fit.CONTAIN, aspect,
                            Radii.all(3f), 0xFFFFFFFF, 1f, false);
                } else {
                    TextureRef icon = icon("file-dark");
                    if (icon != null) {
                        canvas.drawTexture(icon, x + 4f, y + 4f, thumb, thumb, 0xFFFFFFFF);
                    } else {
                        canvas.fillRoundRect(x + 4f, y + 4f, thumb, thumb, Radii.all(4f),
                                Brush.solid(0x14000000));
                    }
                }
            }
            String label = ellipsize(entry.name(), CELL - 6f, metrics);
            canvas.drawText(label, x + 3f, y + CELL + 1f, isSelected ? accent : text, false);
        }
    }

    @Override
    protected void handleEvent(UiEvent event) {
        if (event.type() == PointerEvent.PRESS && ((PointerEvent) event).button() == Keys.MOUSE_LEFT) {
            PointerEvent pointer = (PointerEvent) event;
            int cols = columns();
            float cellW = CELL + GAP;
            int col = (int) Math.floor(pointer.localX() / cellW);
            int row = (int) Math.floor(pointer.localY() / (CELL + LABEL + GAP));
            if (col < 0 || col >= cols || row < 0) {
                return;
            }
            int index = row * cols + col;
            if (index < 0 || index >= entries.size()) {
                return;
            }
            selected = entries.get(index).path();
            event.consume();
            if (listener != null) {
                listener.onPick(entries.get(index));
            }
        }
    }

    private static TextureRef icon(String name) {
        return IconTextures.ref("folder-dark".equals(name)
                ? "nanamusicplayer:textures/gui/icons/folder.png"
                : "nanamusicplayer:textures/gui/icons/file.png");
    }

    /** 返回缓存的缩略图；后台解码尚未完成时返回 null。 */
    private TextureRef texture(Path path) {
        if (textures.containsKey(path)) {
            return textures.get(path);
        }
        if (failed.contains(path) || pending.contains(path)) {
            return null;
        }
        pending.add(path);
        LOADER.execute(() -> {
            Images.Pixels pixels = null;
            try {
                pixels = thumbnail(path);
            } catch (Exception ignored) {
                // 无法读取或不是图片：退回占位图。
            }
            Images.Pixels decoded = pixels;
            Minecraft.getInstance().execute(() -> {
                pending.remove(path);
                if (decoded != null) {
                    try {
                        textures.put(path, Images.upload("pick-thumb:" + path, decoded));
                        if (decoded.height() > 0) {
                            aspects.put(path, decoded.width() / (float) decoded.height());
                        }
                    } catch (Exception error) {
                        failed.add(path);
                    }
                } else {
                    failed.add(path);
                }
                invalidateLayout();
            });
        });
        return null;
    }

    /**
     * 生成缩略图：先按原图最长边计算降采样倍数，让 ImageIO 只解码到目标附近的分辨率，
     * 再用双三次插值缩到不超过 {@link #THUMBNAIL} 的尺寸。这样不会把整张原图读进内存。
     */
    private static Images.Pixels thumbnail(Path path) throws Exception {
        try (ImageInputStream in = ImageIO.createImageInputStream(path.toFile())) {
            if (in == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                if (w <= 0 || h <= 0 || w > Images.MAX_SIZE || h > Images.MAX_SIZE) {
                    return null;
                }
                ImageReadParam param = reader.getDefaultReadParam();
                int sub = Math.max(1, Math.max(w, h) / THUMBNAIL);
                sub = Math.min(sub, Math.max(1, Math.min(w, h)));
                if (sub > 1) {
                    param.setSourceSubsampling(sub, sub, 0, 0);
                }
                BufferedImage source = reader.read(0, param);
                int sw = source.getWidth();
                int sh = source.getHeight();
                float scale = Math.min(1f, THUMBNAIL / (float) Math.max(sw, sh));
                int tw = Math.max(1, Math.round(sw * scale));
                int th = Math.max(1, Math.round(sh * scale));
                BufferedImage target = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = target.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                            RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    graphics.setRenderingHint(RenderingHints.KEY_RENDERING,
                            RenderingHints.VALUE_RENDER_QUALITY);
                    graphics.drawImage(source, 0, 0, tw, th, null);
                } finally {
                    graphics.dispose();
                }
                int[] argb = new int[tw * th];
                target.getRGB(0, 0, tw, th, argb, 0, tw);
                return new Images.Pixels(tw, th, argb);
            } finally {
                reader.dispose();
            }
        }
    }

    private static String ellipsize(String text, float maxWidth, TextMetrics metrics) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (metrics.width(text) * SMALL_FONT <= maxWidth) {
            return text;
        }
        int end = text.length();
        while (end > 0 && metrics.width(text.substring(0, end) + "…") * SMALL_FONT > maxWidth) {
            end--;
        }
        return text.substring(0, end) + "…";
    }
}

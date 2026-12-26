package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.NanaMusicPlayer;
import io.github.ssbaxys.lumina.event.PointerEvent;
import io.github.ssbaxys.lumina.event.UiEvent;
import io.github.ssbaxys.lumina.input.Keys;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.node.UiRoot;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Images;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextureRef;
import io.github.ssbaxys.lumina.widget.Widget;
import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 图片选择器确认后显示的全屏背景位置裁切界面。裁切框与玩家窗口等比例，可以拖动，但不能移出图片。
 */
final class BackgroundCropOverlay extends Widget<BackgroundCropOverlay> {
    private static final float PADDING = 18f;
    private static final float TOOLBAR_HEIGHT = 52f;
    private static final float BUTTON_WIDTH = 72f;
    private static final float BUTTON_HEIGHT = 24f;
    private static final float BUTTON_GAP = 10f;
    private static final float BUTTON_MARGIN = 18f;
    private static final float DEFAULT_TARGET_ASPECT = 780f / 470f;
    private static final float BORDER = 2f;
    private static final int DIM = 0xC0000000;

    private static BackgroundCropOverlay instance;
    private static UiElement hiddenWindow;
    private static long loadToken;

    private final Path source;
    private final float targetAspect;
    private TextureRef texture;
    private int imageWidth;
    private int imageHeight;
    private float imageAspect = 1f;
    private float centerX = 0.5f;
    private float centerY = 0.5f;
    private boolean dragging;
    private float grabX;
    private float grabY;

    private BackgroundCropOverlay(Path source, float targetAspect) {
        super("background-crop");
        this.source = source;
        this.targetAspect = targetAspect > 0f ? targetAspect : DEFAULT_TARGET_ASPECT;
        setHitTestable(true);
    }

    static boolean isOpen() {
        return instance != null;
    }

    /** 在播放器界面之上打开裁切界面。 */
    static void open(Path source) {
        if (source == null) {
            return;
        }
        close();

        UiRoot root = PlayerWindow.uiRoot();
        if (root == null || root.content() == null) {
            return;
        }
        UiElement content = root.content();
        UiElement window = content.findById("window");
        float target = DEFAULT_TARGET_ASPECT;
        if (window != null && window.width() > 0f && window.height() > 0f) {
            target = window.width() / window.height();
        }

        BackgroundCropOverlay overlay = new BackgroundCropOverlay(source, target);
        instance = overlay;
        hiddenWindow = window;
        long token = ++loadToken;

        overlay.absolute(0f, 0f);
        overlay.width(Dim.FILL);
        overlay.height(Dim.FILL);
        content.addChild(overlay);
        if (window != null) {
            window.setVisible(false);
        }
        overlay.load(token);
    }

    /** 关闭裁切界面，不修改当前背景。 */
    static void cancel() {
        close();
    }

    private static void close() {
        BackgroundCropOverlay overlay = instance;
        if (overlay == null) {
            return;
        }
        instance = null;
        loadToken++;
        UiElement parent = overlay.parent();
        if (parent != null) {
            parent.removeChild(overlay);
        }
        if (hiddenWindow != null) {
            hiddenWindow.setVisible(true);
            hiddenWindow.invalidateLayout();
            hiddenWindow = null;
        }
    }

    private void load(long token) {
        Thread thread = new Thread(() -> {
            Images.Pixels pixels;
            try {
                pixels = Images.decode(Files.readAllBytes(source));
            } catch (Exception error) {
                NanaMusicPlayer.LOGGER.warn(
                        "[music] failed to read background image for cropping", error);
                pixels = null;
            }
            Images.Pixels decoded = pixels;
            Minecraft.getInstance().execute(() -> {
                if (instance != this || token != loadToken) {
                    return;
                }
                if (decoded == null) {
                    Toast.show("图片读取失败");
                    close();
                    return;
                }
                TextureRef uploaded = Images.upload(
                        "bgcrop:" + token + ":" + System.nanoTime(), decoded);
                if (uploaded == null) {
                    Toast.show("背景预览失败");
                    close();
                    return;
                }
                texture = uploaded;
                imageWidth = decoded.width();
                imageHeight = decoded.height();
                imageAspect = imageHeight > 0 ? imageWidth / (float) imageHeight : 1f;
                invalidateLayout();
            });
        }, "nanamusicplayer-background-crop");
        thread.setDaemon(true);
        thread.start();
    }

    private float[] imageRect() {
        float availableWidth = Math.max(1f, width() - PADDING * 2f);
        float availableHeight = Math.max(1f, height() - TOOLBAR_HEIGHT - PADDING * 2f);
        float aspect = imageAspect > 0f ? imageAspect : 1f;
        float w = availableWidth;
        float h = w / aspect;
        if (h > availableHeight) {
            h = availableHeight;
            w = h * aspect;
        }
        float x = (width() - w) / 2f;
        float y = PADDING + (availableHeight - h) / 2f;
        return new float[]{x, y, w, h};
    }

    private float[] cropRect() {
        float[] image = imageRect();
        float cropW;
        float cropH;
        if (imageAspect > targetAspect) {
            cropH = image[3];
            cropW = cropH * targetAspect;
        } else {
            cropW = image[2];
            cropH = cropW / targetAspect;
        }
        cropW = Math.min(cropW, image[2]);
        cropH = Math.min(cropH, image[3]);

        float minCenterX = image[0] + cropW / 2f;
        float maxCenterX = image[0] + image[2] - cropW / 2f;
        float minCenterY = image[1] + cropH / 2f;
        float maxCenterY = image[1] + image[3] - cropH / 2f;
        float cx = clamp(image[0] + centerX * image[2], minCenterX, maxCenterX);
        float cy = clamp(image[1] + centerY * image[3], minCenterY, maxCenterY);
        return new float[]{cx - cropW / 2f, cy - cropH / 2f, cropW, cropH};
    }

    private float[] confirmRect() {
        return new float[]{
                width() - BUTTON_MARGIN - BUTTON_WIDTH,
                height() - BUTTON_MARGIN - BUTTON_HEIGHT,
                BUTTON_WIDTH,
                BUTTON_HEIGHT
        };
    }

    private float[] cancelRect() {
        float[] confirm = confirmRect();
        return new float[]{
                confirm[0] - BUTTON_GAP - BUTTON_WIDTH,
                confirm[1],
                BUTTON_WIDTH,
                BUTTON_HEIGHT
        };
    }

    private void dragTo(float pointerX, float pointerY) {
        float[] image = imageRect();
        float[] crop = cropRect();
        float left = clamp(pointerX - grabX, image[0], image[0] + image[2] - crop[2]);
        float top = clamp(pointerY - grabY, image[1], image[1] + image[3] - crop[3]);
        centerX = (left + crop[2] / 2f - image[0]) / image[2];
        centerY = (top + crop[3] / 2f - image[1]) / image[3];
    }

    private void confirm() {
        if (texture == null || imageWidth <= 0 || imageHeight <= 0) {
            return;
        }
        float[] image = imageRect();
        float[] crop = cropRect();
        double left = (crop[0] - image[0]) / image[2];
        double top = (crop[1] - image[1]) / image[3];
        double width = crop[2] / image[2];
        double height = crop[3] / image[3];

        int x = clampInt((int) Math.round(left * imageWidth), 0, imageWidth - 1);
        int y = clampInt((int) Math.round(top * imageHeight), 0, imageHeight - 1);
        int w = clampInt((int) Math.round(width * imageWidth), 1, imageWidth - x);
        int h = clampInt((int) Math.round(height * imageHeight), 1, imageHeight - y);

        Path cropSource = source;
        close();
        BackgroundManager.applyCroppedBackground(cropSource, x, y, w, h);
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        float w = width();
        float h = height();
        canvas.fillRect(0f, 0f, w, h, 0xFF000000);

        if (texture == null) {
            String loading = "正在载入图片…";
            float textWidth = canvas.textMetrics().width(loading);
            float textHeight = canvas.textMetrics().lineHeight();
            canvas.drawText(loading, (w - textWidth) / 2f, (h - textHeight) / 2f,
                    0xFFFFFFFF, true);
        } else {
            float[] image = imageRect();
            float[] crop = cropRect();
            canvas.drawTexture(texture, image[0], image[1], image[2], image[3], 0xFFFFFFFF);

            float left = crop[0];
            float top = crop[1];
            float right = crop[0] + crop[2];
            float bottom = crop[1] + crop[3];
            canvas.fillRect(image[0], image[1], image[2], top - image[1], DIM);
            canvas.fillRect(image[0], bottom, image[2], image[1] + image[3] - bottom, DIM);
            canvas.fillRect(image[0], top, left - image[0], crop[3], DIM);
            canvas.fillRect(right, top, image[0] + image[2] - right, crop[3], DIM);

            canvas.strokeRoundRect(crop[0], crop[1], crop[2], crop[3], Radii.all(0f),
                    BORDER, 0xFFFFFFFF);
            String hint = "拖动方框选择背景显示位置 · Esc 取消";
            float hintX = PADDING;
            float hintY = h - BUTTON_MARGIN - BUTTON_HEIGHT;
            canvas.drawText(hint, hintX, hintY + (BUTTON_HEIGHT
                    - canvas.textMetrics().lineHeight()) / 2f, 0xB0FFFFFF, true);
        }

        drawButtons(canvas);
    }

    private void drawButtons(Canvas canvas) {
        float[] cancel = cancelRect();
        float[] confirm = confirmRect();
        boolean canConfirm = texture != null;
        drawButton(canvas, cancel, "取消", 0x33FFFFFF, 0xFFFFFFFF);
        drawButton(canvas, confirm, "确定",
                canConfirm ? 0xFFFFFFFF : 0x33FFFFFF,
                canConfirm ? 0xFF202020 : 0x88FFFFFF);
    }

    private void drawButton(Canvas canvas, float[] box, String label, int background,
                            int foreground) {
        Radii radii = Radii.all(4f);
        canvas.fillRoundRect(box[0], box[1], box[2], box[3], radii, Brush.solid(background));
        canvas.strokeRoundRect(box[0], box[1], box[2], box[3], radii, 1f, 0x55FFFFFF);
        float textWidth = canvas.textMetrics().width(label);
        float textHeight = canvas.textMetrics().lineHeight();
        canvas.drawText(label, box[0] + (box[2] - textWidth) / 2f,
                box[1] + (box[3] - textHeight) / 2f, foreground, true);
    }

    @Override
    protected void handleEvent(UiEvent event) {
        if (!(event instanceof PointerEvent pointer)) {
            return;
        }
        float x = pointer.localX();
        float y = pointer.localY();
        if (pointer.type() == PointerEvent.PRESS
                && pointer.button() == Keys.MOUSE_LEFT && texture != null) {
            float[] crop = cropRect();
            if (inside(crop, x, y)) {
                dragging = true;
                grabX = x - crop[0];
                grabY = y - crop[1];
            }
            event.consume();
        } else if (pointer.type() == PointerEvent.DRAG && dragging) {
            dragTo(x, y);
            invalidateLayout();
            event.consume();
        } else if (pointer.type() == PointerEvent.RELEASE) {
            dragging = false;
            event.consume();
        } else if (pointer.type() == PointerEvent.CLICK
                && pointer.button() == Keys.MOUSE_LEFT) {
            if (inside(cancelRect(), x, y)) {
                close();
            } else if (texture != null && inside(confirmRect(), x, y)) {
                confirm();
            }
            event.consume();
        }
    }

    private static boolean inside(float[] box, float x, float y) {
        return x >= box[0] && x <= box[0] + box[2]
                && y >= box[1] && y <= box[1] + box[3];
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(value, max));
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }
}

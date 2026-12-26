package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.client.ui.PlayerWindow;
import io.github.ssbaxys.lumina.anim.Animation;
import io.github.ssbaxys.lumina.event.PointerEvent;
import io.github.ssbaxys.lumina.event.UiEvent;
import io.github.ssbaxys.lumina.input.Keys;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.node.UiRoot;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.ColorStops;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextMetrics;
import io.github.ssbaxys.lumina.widget.Widget;
import net.minecraft.client.Minecraft;

/**
 * 屏幕歌词的拖动定位编辑器：隐藏主窗口，显示与歌词块同尺寸的渐变边框，
 * 并在按 Esc 时写回偏移量。
 */
public final class LyricEditor extends Widget<LyricEditor> implements Animation {
    private static final float BORDER = 2f;
    private static final float RADIUS = 6f;
    private static final int GRADIENT_A = 0xFFFF7AA8;
    private static final int GRADIENT_B = 0xFF8C8CFF;
    /** 完成一次完整颜色循环所需秒数。 */
    private static final float FLOW_PERIOD = 3.2f;
    private static float flowPhase;

    private static LyricEditor instance;
    private static UiElement hiddenWindow;
    private static float baseX;
    private static float baseY;
    private static float boxX;
    private static float boxY;
    private static float boxW;
    private static float boxH;
    /** 实际预览框顶部相对 blockY 的偏移（上方块换行/翻译会把它抬高）。 */
    private static float frameTopOffset;
    /** 实际预览框高度（包含翻译行和换行）。 */
    private static float frameHeight;
    private static boolean dragging;
    private static float grabDX;
    private static float grabDY;

    private LyricEditor() {
        super("lyric-editor");
    }

    public static boolean isOpen() {
        return instance != null;
    }

    /** 按当前歌词设置进入定位模式。 */
    static void open() {
        if (instance != null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        var font = minecraft.font;
        int screenWidth = minecraft.getWindow().getGuiScaledWidth();
        int screenHeight = minecraft.getWindow().getGuiScaledHeight();

        float lyricScale = com.nana.musicplayer.config.MusicPlayerConfig.lyricFontScale();
        boolean fragments = "fragments".equalsIgnoreCase(
                com.nana.musicplayer.config.MusicPlayerConfig.lyricPreset());
        int lines = fragments ? 1
                : com.nana.musicplayer.config.MusicPlayerConfig.lyricLines();
        int lineGap = com.nana.musicplayer.config.MusicPlayerConfig.lyricLineGap();

        int currentHeight = Math.round(font.lineHeight * lyricScale);
        int contextHeight = currentHeight;
        // 名义 blockY 仍按原来的行高 + 行距计算，保持拖动保存后的位置语义不变；
        // 实际框体使用 HUD 同样的块布局，额外计入翻译行和换行后的高度。
        boxH = (lines - 1) * (contextHeight + lineGap) + currentHeight;
        refreshFrameMetrics();

        String position = com.nana.musicplayer.config.MusicPlayerConfig.lyricPosition();
        int horizontal = position.endsWith("_left") ? 0 : position.endsWith("_right") ? 2 : 1;
        int vertical = position.startsWith("top") ? 0 : position.startsWith("middle") ? 1 : 2;
        baseX = switch (horizontal) {
            case 0 -> 8f;
            case 2 -> screenWidth - boxW - 8f;
            default -> (screenWidth - boxW) / 2f;
        };
        baseY = switch (vertical) {
            case 0 -> 8f;
            case 1 -> (screenHeight - boxH) / 2f;
            default -> screenHeight - boxH - 16f;
        };
        boxX = baseX + screenWidth
                * com.nana.musicplayer.config.MusicPlayerConfig.lyricOffsetX() / 100f;
        boxY = baseY + screenHeight
                * com.nana.musicplayer.config.MusicPlayerConfig.lyricOffsetY() / 100f;
        clamp(screenWidth, screenHeight);

        UiRoot root = PlayerWindow.uiRoot();
        if (root == null || root.content() == null) {
            return;
        }
        instance = new LyricEditor();
        instance.absolute(0f, 0f);
        instance.width(Dim.FILL);
        instance.height(Dim.FILL);
        root.content().addChild(instance);
        instance.attachAnimation();

        hiddenWindow = root.content().findById("window");
        if (hiddenWindow != null) {
            hiddenWindow.setVisible(false);
        }
    }

    /** 退出该模式；{@code save} 为 true 时把偏移写入配置。 */
    static void close(boolean save) {
        if (instance == null) {
            return;
        }
        if (save) {
            Minecraft minecraft = Minecraft.getInstance();
            int screenWidth = Math.max(1, minecraft.getWindow().getGuiScaledWidth());
            int screenHeight = Math.max(1, minecraft.getWindow().getGuiScaledHeight());
            float offsetX = (boxX - baseX) / screenWidth * 100f;
            float offsetY = (boxY - baseY) / screenHeight * 100f;
            com.nana.musicplayer.config.MusicPlayerConfig.setLyricOffsetX(
                    Math.max(-100f, Math.min(100f, offsetX)));
            com.nana.musicplayer.config.MusicPlayerConfig.setLyricOffsetY(
                    Math.max(-100f, Math.min(100f, offsetY)));
            PlayerWindow.refreshLyricSettings();
        }
        UiElement parent = instance.parent();
        if (parent != null) {
            parent.removeChild(instance);
        }
        instance = null;
        com.nana.musicplayer.client.lyric.LyricHud.clearEditorPosition();
        if (hiddenWindow != null) {
            hiddenWindow.setVisible(true);
            hiddenWindow.invalidateLayout();
            hiddenWindow = null;
        }
    }

    private static void refreshFrameMetrics() {
        float[] metrics = com.nana.musicplayer.client.lyric.LyricHud.previewBlockMetrics();
        boxW = metrics[0];
        frameTopOffset = metrics[1];
        frameHeight = metrics[2];
    }

    private static void clamp(int screenWidth, int screenHeight) {
        // 允许把编辑框拖出屏幕，只限制配置能保存的 ±100% 偏移范围。
        boxX = Math.max(baseX - screenWidth, Math.min(boxX, baseX + screenWidth));
        boxY = Math.max(baseY - screenHeight, Math.min(boxY, baseY + screenHeight));
    }

    private void attachAnimation() {
        if (root() != null) {
            root().animator().start(this);
        }
    }

    @Override
    public boolean tick(float dt) {
        flowPhase = (flowPhase + dt / FLOW_PERIOD) % 1f;
        refreshFrameMetrics();
        com.nana.musicplayer.client.lyric.LyricHud.setEditorPosition(boxX, boxY);
        if (isOpen()) {
            invalidateLayout();   // 重绘移动中的边框
        }
        return true;
    }

    /** 循环的三段渐变；滚动偏移会让颜色沿边框流动。 */
    private static Brush borderBrush() {
        return io.github.ssbaxys.lumina.render.Brush.linear(45f,
                        ColorStops.even(GRADIENT_A, GRADIENT_B, GRADIENT_A))
                .withRepeating(true)
                .withOffset(flowPhase);
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        float width = width();
        float height = height();
        // 将世界稍微压暗，让边框更易看清。
        float frameY = boxY + frameTopOffset;
        canvas.fillRect(0f, 0f, width, height, 0x22000000);
        canvas.fillRoundRect(boxX, frameY, boxW, frameHeight, Radii.all(RADIUS),
                Brush.solid(0x1AFFFFFF));
        canvas.strokeRoundRect(boxX, frameY, boxW, frameHeight, Radii.all(RADIUS), BORDER,
                borderBrush());
        String hint = "拖动调整位置 · Esc 完成";
        float textWidth = canvas.textMetrics().width(hint);
        float hintX = Math.max(4f, Math.min(boxX, width - textWidth - 4f));
        float hintY = frameY - 14f < 4f ? frameY + frameHeight + 4f : frameY - 14f;
        canvas.drawText(hint, hintX, hintY, 0xFFFFFFFF, true);
    }

    @Override
    protected void handleEvent(UiEvent event) {
        if (event instanceof PointerEvent pointer) {
            if (pointer.type() == PointerEvent.PRESS && pointer.button() == Keys.MOUSE_LEFT) {
                float lx = pointer.localX();
                float ly = pointer.localY();
                float frameY = boxY + frameTopOffset;
                if (lx >= boxX && lx <= boxX + boxW
                        && ly >= frameY && ly <= frameY + frameHeight) {
                    dragging = true;
                    grabDX = lx - boxX;
                    grabDY = ly - frameY;
                    event.consume();
                }
            } else if (pointer.type() == PointerEvent.DRAG && dragging) {
                boxX = pointer.localX() - grabDX;
                boxY = pointer.localY() - grabDY - frameTopOffset;
                Minecraft minecraft = Minecraft.getInstance();
                clamp(minecraft.getWindow().getGuiScaledWidth(),
                        minecraft.getWindow().getGuiScaledHeight());
                invalidateLayout();
                event.consume();
            } else if (pointer.type() == PointerEvent.RELEASE) {
                dragging = false;
            }
        }
    }
}

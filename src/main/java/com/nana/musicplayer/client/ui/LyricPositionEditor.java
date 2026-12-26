package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.client.lyric.LyricHud;
import com.nana.musicplayer.config.MusicPlayerConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 用于拖动歌词块的透明屏幕。
 *
 * <p>显示歌词及其包围框外框，鼠标拖动时直接写入配置中的偏移量；关闭屏幕只负责退出。</p>
 */
public final class LyricPositionEditor extends Screen {

    private static final int OUTLINE = 0xFFFFFFFF;
    private static final int OUTLINE_SHADOW = 0x80000000;

    public LyricPositionEditor() {
        super(Component.literal("lyric position"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // 先绘制歌词（屏幕已打开，因此强制绘制），再绘制外框。
        LyricHud.render(graphics, true);
        int[] rect = LyricHud.blockRect();
        int left = rect[0];
        int top = rect[1];
        int right = rect[2];
        int bottom = rect[3];
        if (right <= left || bottom <= top) {
            return;
        }
        graphics.fill(left - 1, top - 1, right + 1, top, OUTLINE_SHADOW);
        graphics.fill(left - 1, bottom, right + 1, bottom + 1, OUTLINE_SHADOW);
        graphics.fill(left - 1, top, left, bottom, OUTLINE_SHADOW);
        graphics.fill(right, top, right + 1, bottom, OUTLINE_SHADOW);
        graphics.fill(left, top, right, top + 1, OUTLINE);
        graphics.fill(left, bottom - 1, right, bottom, OUTLINE);
        graphics.fill(left, top, left + 1, bottom, OUTLINE);
        graphics.fill(right - 1, top, right, bottom, OUTLINE);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button != 0 || minecraft == null || minecraft.getWindow() == null) {
            return true;
        }
        float width = minecraft.getWindow().getGuiScaledWidth();
        float height = minecraft.getWindow().getGuiScaledHeight();
        if (width <= 0 || height <= 0) {
            return true;
        }
        MusicPlayerConfig.setLyricOffsetX(MusicPlayerConfig.lyricOffsetX()
                + (float) (dragX / width * 100f));
        MusicPlayerConfig.setLyricOffsetY(MusicPlayerConfig.lyricOffsetY()
                + (float) (dragY / height * 100f));
        return true;
    }

    @Override
    public void onClose() {
        // 每次拖动时偏移已经保存；这里只需退出编辑器。
        Minecraft.getInstance().setScreen(null);
    }
}

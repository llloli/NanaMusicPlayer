package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.anim.AnimatedFloat;
import io.github.ssbaxys.lumina.anim.Animation;
import io.github.ssbaxys.lumina.anim.Spring;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.Widget;

/**
 * 设置列表的选中页签背景：一条与页签行同尺寸的圆角带，会弹性滑到当前选中的页签，
 * 而不是直接跳过去。
 */
final class SettingsTabIndicator extends Widget<SettingsTabIndicator> implements Animation {
    private AnimatedFloat y;
    private float target;
    private float barWidth = 40f;
    private float barHeight = 20f;
    private float barX;

    SettingsTabIndicator() {
        super("settings-tab-indicator");
        setHitTestable(false);
        setFocusable(false);
    }

    void setTarget(float y) {
        this.target = y;
    }

    /** 选中带在本覆盖层中的位置和尺寸（与页签行的盒子相同）。 */
    void setBar(float x, float width, float height) {
        this.barX = x;
        this.barWidth = width;
        this.barHeight = height;
    }

    @Override
    protected void onAttach() {
        y = new AnimatedFloat(root().animator(), target).spring(Spring.SNAPPY);
        root().animator().start(this);
    }

    @Override
    public boolean tick(float dt) {
        if (y != null) {
            y.animateTo(target);
        }
        return true;
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        if (y == null) {
            return;
        }
        // 使用主题强调色着色，使选中态跟随主题颜色。
        int accent = style.get(Styles.ACCENT_COLOR);
        if (accent == 0) {
            accent = PlayerWindow.accentColor();
        }
        // 与悬停行占位相同，但颜色稍强，保证选中态清晰可辨。
        canvas.fillRoundRect(barX, y.get(), barWidth, barHeight, Radii.all(6f),
                Brush.solid(Color.withAlpha(accent, 0xA0)));
    }
}

package io.github.ssbaxys.lumina.widget;

import io.github.ssbaxys.lumina.geom.Insets;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.style.Styles;

/**
 * 文本衬底标签。背景矩形可以单独用 CSS 的 {@code background-expand} 调整大小，
 * 用 {@code background-offset} 调整位置，文字和布局不受影响。
 */
public final class TextBackground extends Label {

    public TextBackground() {
        super("");
        styleClass("label textbg");
    }

    @Override
    protected void paintBackground(Canvas canvas) {
        Insets expand = style.get(Styles.BACKGROUND_EXPAND);
        float x = -expand.left() + style.get(Styles.BACKGROUND_OFFSET_X);
        float y = -expand.top() + style.get(Styles.BACKGROUND_OFFSET_Y);
        float w = width() + expand.left() + expand.right();
        float h = height() + expand.top() + expand.bottom();
        // 过度缩小时保留零尺寸，不让矩形反向翻转。
        if (w < 0f) {
            x += w;
            w = 0f;
        }
        if (h < 0f) {
            y += h;
            h = 0f;
        }
        paintBackground(canvas, x, y, w, h, style.get(Styles.RADIUS));
    }

    @Override
    protected float extraPaintExtent() {
        Insets expand = style.get(Styles.BACKGROUND_EXPAND);
        float dx = style.get(Styles.BACKGROUND_OFFSET_X);
        float dy = style.get(Styles.BACKGROUND_OFFSET_Y);
        float left = Math.max(0f, expand.left() - dx);
        float right = Math.max(0f, expand.right() + dx);
        float top = Math.max(0f, expand.top() - dy);
        float bottom = Math.max(0f, expand.bottom() + dy);
        return Math.max(Math.max(left, right), Math.max(top, bottom));
    }
}

package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.markup.Markup;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.TextMetrics;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.Label;

/**
 * 会按自身边界自动缩小文字的标签。
 *
 * <p>Lumina 的 {@link Label} 用当前字体测量内容，字体变化时会把容器撑大。这个标签保留
 * 同样的测量行为，但绘制时如果文字超过已分配的内容区，会按比例缩小到刚好放下；容器
 * 只要固定宽高，就不会再被字体反向撑开。</p>
 */
final class FitLabel extends Label {

    private static boolean registered;
    private final boolean center;

    private FitLabel(boolean center) {
        super("");
        this.center = center;
    }

    /** 注册 HTML 自定义标签：{@code fitlabel} 左对齐，{@code centerfitlabel} 居中。 */
    static synchronized void register() {
        if (registered) {
            return;
        }
        registered = true;
        Markup.tag("fitlabel", (node, ctx) -> {
            FitLabel label = new FitLabel(false);
            ctx.bindText(node, label::text);
            return label;
        });
        Markup.tag("centerfitlabel", (node, ctx) -> {
            FitLabel label = new FitLabel(true);
            ctx.bindText(node, label::text);
            return label;
        });
    }

    @Override
    public FitLabel scale(float scale) {
        setStyle(inlineStyle().toBuilder().set(Styles.FONT_SCALE, scale).build());
        return this;
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        String value = text();
        if (value.isEmpty()) {
            return;
        }
        float requested = style.get(Styles.FONT_SCALE);
        if (!(requested > 0f)) {
            requested = 1f;
        }
        TextMetrics metrics = canvas.textMetrics();
        float textWidth = metrics.width(value) * requested;
        float textHeight = metrics.lineHeight() * requested;
        float availableWidth = Math.max(0f, width() - padding().horizontal());
        float availableHeight = Math.max(0f, height() - padding().vertical());
        if (availableWidth <= 0f || availableHeight <= 0f) {
            return;
        }
        float fit = 1f;
        if (textWidth > availableWidth) {
            fit = Math.min(fit, availableWidth / textWidth);
        }
        if (textHeight > availableHeight) {
            fit = Math.min(fit, availableHeight / textHeight);
        }
        float drawScale = requested * Math.max(0f, fit);
        float drawWidth = textWidth * fit;
        float drawHeight = textHeight * fit;
        float x = padding().left();
        if (center) {
            x += (availableWidth - drawWidth) / 2f;
        }
        float y = padding().top() + (availableHeight - drawHeight) / 2f;
        int color = style.get(Styles.TEXT_COLOR);
        boolean shadow = style.get(Styles.TEXT_SHADOW);
        if (Math.abs(drawScale - 1f) < 0.0001f) {
            canvas.drawText(value, x, y, color, shadow);
            return;
        }
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(drawScale, drawScale);
        canvas.drawText(value, 0f, 0f, color, shadow);
        canvas.restore();
    }
}

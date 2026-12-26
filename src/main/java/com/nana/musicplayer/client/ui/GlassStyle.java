package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Radii;

/**
 * Java Canvas 手绘玻璃件的边缘折射高光。
 *
 * <p>光向、法线和折射取样统一由 Lumina 的 {@code GLASS_RIM} 着色器处理；调用 {@link #rim} 前，
 * 控件应先用 {@code drawBackdropBlur(...)} 捕获自己的模糊背景。没有模糊背景时 Lumina 会退回渐变描边。</p>
 */
final class GlassStyle {
    private static final float RIM_WIDTH = 0.8f;

    private GlassStyle() {
    }

    /** 在已经画好的毛玻璃形状上叠加边缘折射高光。 */
    static void rim(Canvas canvas, float x, float y, float w, float h, Radii radii) {
        canvas.drawGlassRim(x, y, w, h, radii, RIM_WIDTH);
    }
}

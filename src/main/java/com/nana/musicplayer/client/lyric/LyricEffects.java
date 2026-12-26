package com.nana.musicplayer.client.lyric;

/**
 * 单次绘制通道的效果参数。每层都有自己的透明度，因此可以混合样式而不必把
 * 数值写进着色器。
 *
 * <p>当前描边由 {@link LyricGlowRenderer} 的屏幕空间通道单独处理，本记录中的
 * 描边字段不再参与绘制。</p>
 *
 * @param color           内发光使用的 RGB 色调
 * @param outlineWidth    旧描边宽度字段，当前绘制路径不使用
 * @param outlineOpacity  旧描边透明度字段，当前绘制路径不使用
 * @param innerGlowWidth  内发光衰减宽度，单位为屏幕像素（0 关闭）
 * @param innerGlowOpacity 内发光透明度 0..1
 * @param gradient        是否启用跟随进度的渐变填充
 * @param gradientStart   第一段（深色）的 RGB
 * @param gradientMid     中间段（鲜艳）的 RGB
 * @param gradientEnd     最后一段（浅色）的 RGB
 * @param gradientBoundary 边界 x（GUI 像素，鲜艳 -> 浅色从这里开始）
 * @param gradientBand    第一段过渡宽度（深色 -> 鲜艳），GUI 像素
 * @param gradientBand2   第二段过渡宽度（鲜艳 -> 浅色），GUI 像素
 */
public record LyricEffects(
        int color,
        float outlineWidth,
        float outlineOpacity,
        float innerGlowWidth,
        float innerGlowOpacity,
        boolean gradient,
        int gradientStart,
        int gradientMid,
        int gradientEnd,
        float gradientBoundary,
        float gradientBand,
        float gradientBand2) {

    public static final LyricEffects NONE =
            new LyricEffects(0xFFFFFF, 0f, 0f, 0f, 0f, false, 0, 0, 0, 0f, 0f, 0f);

    public LyricEffects withGradient(boolean enabled, int start, int mid, int end,
                                     float boundary, float band, float band2) {
        return new LyricEffects(color, outlineWidth, outlineOpacity,
                innerGlowWidth, innerGlowOpacity,
                enabled, start, mid, end, boundary, band, band2);
    }

    /** 为退场动画平移渐变边界，不修改原对象。 */
    public LyricEffects shiftGradient(float dx) {
        if (!gradient) {
            return this;
        }
        return new LyricEffects(color, outlineWidth, outlineOpacity,
                innerGlowWidth, innerGlowOpacity, true,
                gradientStart, gradientMid, gradientEnd,
                gradientBoundary + dx, gradientBand, gradientBand2);
    }

    public LyricEffects withInnerGlow(float opacity) {
        return new LyricEffects(color, outlineWidth, outlineOpacity,
                innerGlowWidth, opacity,
                gradient, gradientStart, gradientMid, gradientEnd,
                gradientBoundary, gradientBand, gradientBand2);
    }
}

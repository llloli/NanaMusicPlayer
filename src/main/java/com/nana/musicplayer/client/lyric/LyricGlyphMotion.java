package com.nana.musicplayer.client.lyric;

/**
 * 一行歌词的逐字符 3D 运动。每个数组都按行内全局字符索引取值。
 * 偏移使用屏幕空间像素；旋转使用角度；z 是深度（负值表示在屏幕平面之后）。
 */
public final class LyricGlyphMotion {

    public final float[] offsetX;
    public final float[] offsetY;
    public final float[] offsetZ;
    public final float[] rotX;
    public final float[] rotY;
    public final float[] rotZ;
    public final float[] scale;
    /** 额外的字形高度（屏幕像素）；底边保持固定。 */
    public final float[] stretchY;
    /** 逐字符透明度，与 {@link #alpha} 相乘。 */
    public final float[] charAlpha;
    /** 行级透明度乘数（淡入/淡出）。 */
    public float alpha = 1f;
    /** 透视中心；NaN 表示使用屏幕中心。 */
    public float cameraX = Float.NaN;
    public float cameraY = Float.NaN;

    public LyricGlyphMotion(int length) {
        int n = Math.max(0, length);
        offsetX = new float[n];
        offsetY = new float[n];
        offsetZ = new float[n];
        rotX = new float[n];
        rotY = new float[n];
        rotZ = new float[n];
        scale = new float[n];
        stretchY = new float[n];
        charAlpha = new float[n];
        for (int i = 0; i < n; i++) {
            scale[i] = 1f;
            charAlpha[i] = 1f;
        }
    }

    public int length() {
        return scale.length;
    }
}

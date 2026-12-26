package com.nana.musicplayer.client.ui;

/**
 * 根据当前屏幕解析 UI 尺寸，而不是使用写死的像素值。
 *
 * <p>布局按 {@link #DESIGN_WIDTH} x {@link #DESIGN_HEIGHT} 设计后再整体缩放，因此播放器
 * 窗口在任何分辨率下都保持相同的视觉比例：</p>
 *
 * <ul>
 *   <li>{@link #scale()} 在跟随游戏缩放时由屏幕宽度按目标窗口宽度 / 设计宽度计算；关闭
 *       跟随后再乘上设置中的自定义缩放（GUI 缩放配置的 {@code customZoomScale}）；</li>
 *   <li>窗口尺寸为 {@code DESIGN * scale}（高度还受屏幕高度 90% 的上限约束）——窗口会随
 *       内容一起缩小 / 放大；</li>
 *   <li>所有控件尺寸都经过 {@link #px(float)}，所有字号都经过 {@link #font(float)}。</li>
 * </ul>
 */
public record UiMetrics(int screenWidth, int screenHeight,
                        float windowWidth, float windowHeight, float scale) {
    public static final float DESIGN_WIDTH = 780f;
    public static final float DESIGN_HEIGHT = 470f;

    /** 窗口占屏幕宽度的目标比例。 */
    public static final float WIDTH_RATIO = 0.55f;

    /** 窗口使用的高度不超过屏幕高度的这个比例。 */
    public static final float MAX_HEIGHT_RATIO = 0.90f;

    private static final float MIN_SCALE = 0.52f;
    private static final float MAX_SCALE = 1.35f;

    public static UiMetrics forScreen(int screenWidth, int screenHeight) {
        return forScreen(screenWidth, screenHeight, true, 1f);
    }

    public static UiMetrics forScreen(int screenWidth, int screenHeight,
                                      boolean followGameScale, float customScale) {
        // “默认”尺寸 = 跟随游戏缩放时选出的尺寸。自定义倍数在此基础上叠加，
        // 因此 1.0x 始终与默认尺寸完全一致。
        float automatic = clamp(screenWidth * WIDTH_RATIO / DESIGN_WIDTH, MIN_SCALE, MAX_SCALE);
        float scale;
        if (followGameScale) {
            scale = automatic;
        } else {
            float maxByScreen = Math.max(MIN_SCALE, screenWidth * 0.95f / DESIGN_WIDTH);
            // 自定义缩放可以低于自动缩放下限，也可以放大到屏幕允许的最大值。
            scale = clamp(automatic * Math.max(0.25f, customScale),
                    0.25f, Math.min(4f, maxByScreen));
        }

        // 窗口与所有控件使用同一个缩放系数，避免窗口和内容各自使用不同缩放；
        // 高度还受屏幕高度上限约束。
        float width = DESIGN_WIDTH * scale;
        float height = Math.min(DESIGN_HEIGHT * scale, screenHeight * MAX_HEIGHT_RATIO);
        return new UiMetrics(screenWidth, screenHeight, width, height, scale);
    }

    /** 缩放设计空间的像素值。 */
    public float px(float designPixels) {
        return designPixels * scale;
    }

    /** 缩放字号、取整到整像素，并保证仍可阅读。 */
    public float font(float designPixels) {
        return Math.max(6f, Math.round(designPixels * scale));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}

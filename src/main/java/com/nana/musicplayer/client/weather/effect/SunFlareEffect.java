package com.nana.musicplayer.client.weather.effect;

import com.nana.musicplayer.client.weather.WeatherEffect;
import com.nana.musicplayer.client.weather.WeatherEngine;
import io.github.ssbaxys.lumina.render.BlendMode;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.ColorStops;

/**
 * 晴天白天镜头光晕、局部太阳星芒和日晕。
 *
 * <p>不绘制太阳圆盘，也不再把太阳光做成横贯窗口的矩形光束。光源最后落在窗口右上角，
 * 光芒只在光源附近：一簇长短不一的细放射芒像星芒一样向外展开，最外圈再加一个很淡的
 * 22° 日晕——从内到外按红到紫的色散顺序。日晕使用单个径向渐变绘制，边缘透明度渐隐，
 * 不再叠加多条同心色带，因此不会出现一圈圈可见的彩色棱镜纹。星芒只靠射线本身在汇聚处
 * 重叠，没有太阳圆盘或独立的中心光球。</p>
 *
 * <p>镜头光晕路径仍是 5 个柔和圆形散景光斑，光斑位置会随入场旋转角度变化并互相重叠。
 * 夜间镜头光晕、星芒和日晕都会跟随游戏时间淡出，只有晴天白天显示。</p>
 *
 * <p>主界面重新打开、天气引擎重新创建时播放 1.35 秒入场动画：光源从右上角外移入，
 * 星芒、日晕和镜头光晕路径随镜头从 -30 度转回正位，期间横向压缩、纵向拉伸模拟透视。
 * 结束后保持正常比例和静止。</p>
 */
public final class SunFlareEffect implements WeatherEffect {
    private static final float OPEN_DURATION = 1.35f;
    private static final float APPEAR_DURATION = 0.30f;
    private static final float OPEN_ROTATION = (float) Math.toRadians(-30.0);

    // 太阳光源进入窗口后的位置（不绘制太阳本体）。
    private static final float SOURCE_FINAL_X = 0.86f;
    private static final float SOURCE_FINAL_Y = 0.14f;
    private static final float SOURCE_START_X = 1.12f;
    private static final float SOURCE_START_Y = -0.10f;

    // 沿光源到屏幕中心的连线排列；t=1 时在屏幕中心。
    private static final float[] GHOST_T =
            {0.32f, 0.56f, 0.63f, 0.86f, 0.95f};
    // 每个光斑在旋转过程中的径向漂移量；turn=1 是 -30 度，turn=0 是正位。
    // 第 2/3 个在第 0.47 左右重合，第 4/5 个在第 0.75 左右重合。
    private static final float[] GHOST_DRIFT =
            {-0.02f, 0.10f, -0.05f, 0.06f, -0.06f};
    private static final float[] GHOST_RADIUS =
            {0.028f, 0.072f, 0.036f, 0.056f, 0.046f};
    private static final float[] GHOST_ALPHA =
            {0.12f, 0.07f, 0.12f, 0.06f, 0.10f};
    private static final int[] GHOST_COLOR =
            {0xFFD7C1FF, 0xFFB6DEFF, 0xFFFFB9E7, 0xFFD8D8FF, 0xFFBDFFE1};

    // 放射状星芒：36 条更淡的细芒，长度、宽度和亮度用固定相位变化，避免每帧闪烁。
    private static final int STAR_RAY_COUNT = 36;
    private static final float STAR_MIN_LENGTH = 0.10f;
    private static final float STAR_LENGTH_SPAN = 0.16f;
    private static final float STAR_MIN_WIDTH = 0.0011f;
    private static final float STAR_WIDTH_SPAN = 0.0013f;
    private static final float STAR_MIN_ALPHA = 0.020f;
    private static final float STAR_ALPHA_SPAN = 0.030f;
    private static final int STAR_COLOR = 0xFFFFF1D6;

    // 22° 日晕：单个径向渐变完成红到紫的色散和边缘模糊，避免叠出可见色带。
    // 渐变圆半径 0.50 个短边；透明内区、约 0.37~0.44 的光谱色带，以及内外各约 0.07
    // 短边的慢速渐隐过渡。这样彩虹环的内外边缘不会像“套上去的圆环”。
    private static final float HALO_FILL_RADIUS = 0.50f;
    private static final ColorStops HALO_STOPS = createHaloStops();

    private float time;

    @Override
    public String id() {
        return "sun";
    }

    @Override
    public void update(WeatherEngine engine, float dt) {
        if (dt > 0f) {
            time += dt;
        }
    }

    @Override
    public void renderScene(Canvas canvas, WeatherEngine engine) {
        float clear = engine.channels().clearCloudWeight();
        if (clear <= 0.001f) {
            return;
        }
        float width = engine.width();
        float height = engine.height();
        if (width <= 1f || height <= 1f) {
            return;
        }

        float progress = clamp01(time / OPEN_DURATION);
        float eased = progress * progress * (3f - 2f * progress);
        float appear = smoothstep01(time / APPEAR_DURATION);
        // 镜头光晕、星芒和日晕只在白天显示；黄昏/黎明随游戏时间淡入淡出。
        float day = 1f - engine.channels().nightFactor();
        float intensity = clear * appear * day;
        if (intensity <= 0.001f) {
            return;
        }

        float rotation = OPEN_ROTATION * (1f - eased);
        // turn 就是当前角度占 -30 度的比例：入场时为 1，转正后为 0。
        float turn = 1f - eased;
        float perspectiveX = 1f - 0.18f * (1f - eased);
        float perspectiveY = 1f + 0.10f * (1f - eased);
        float sourceX = lerp(SOURCE_START_X, SOURCE_FINAL_X, eased) * width;
        float sourceY = lerp(SOURCE_START_Y, SOURCE_FINAL_Y, eased) * height;
        float minDim = Math.min(width, height);

        canvas.save();
        canvas.setBlendMode(BlendMode.ADD);
        drawHalo(canvas, sourceX, sourceY, minDim, perspectiveX, perspectiveY, intensity);
        drawStarRays(canvas, sourceX, sourceY, minDim, rotation,
                perspectiveX, perspectiveY, intensity);
        drawLensFlare(canvas, sourceX, sourceY, width, height, minDim,
                rotation, turn, perspectiveX, perspectiveY, intensity);
        canvas.restore();
    }

    private void drawLensFlare(Canvas canvas, float sourceX, float sourceY,
                               float width, float height, float minDim,
                               float rotation, float turn, float perspectiveX,
                               float perspectiveY, float intensity) {
        float centerX = width * 0.5f;
        float centerY = height * 0.5f;
        float toCenterX = centerX - sourceX;
        float toCenterY = centerY - sourceY;
        float distance = (float) Math.hypot(toCenterX, toCenterY);
        // 光晕轴线跟随镜头一起旋转；透视压窄/拉伸同步作用在轴线偏移上。
        float axisAngle = (float) Math.atan2(toCenterY, toCenterX) + rotation;
        float axisX = (float) Math.cos(axisAngle) * distance * perspectiveX;
        float axisY = (float) Math.sin(axisAngle) * distance * perspectiveY;

        for (int i = 0; i < GHOST_T.length; i++) {
            // 角度变化会改变光斑在轴线上的位置，让部分光斑靠拢或重叠。
            float t = GHOST_T[i] + GHOST_DRIFT[i] * turn;
            float radius = minDim * GHOST_RADIUS[i];
            float alpha = GHOST_ALPHA[i] * intensity;
            if (radius <= 0.2f || alpha <= 0.001f) {
                continue;
            }
            float x = sourceX + axisX * t;
            float y = sourceY + axisY * t;
            drawBokehGhost(canvas, x, y, radius, GHOST_COLOR[i], alpha,
                    perspectiveX, perspectiveY);
        }
    }

    /** 柔和圆形散景光斑：中心淡、中段稍亮、外缘渐隐，并叠加两圈很淡的色散光。 */
    private static void drawBokehGhost(Canvas canvas, float x, float y, float radius,
                                       int color, float alpha, float perspectiveX,
                                       float perspectiveY) {
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(perspectiveX, perspectiveY);

        canvas.fillCircle(0f, 0f, radius * 1.10f,
                Brush.radial(0.5f, 0.5f, 0.5f,
                        Color.withAlpha(0xFF9DEAFF, alpha * 0.07f),
                        Color.withAlpha(0xFF9DEAFF, 0f)));
        canvas.fillCircle(0f, 0f, radius * 1.04f,
                Brush.radial(0.5f, 0.5f, 0.5f,
                        Color.withAlpha(0xFFFF9ED8, alpha * 0.06f),
                        Color.withAlpha(0xFFFF9ED8, 0f)));

        canvas.fillCircle(0f, 0f, radius,
                Brush.radial(0.5f, 0.5f, 0.5f,
                        Color.withAlpha(color, alpha * 0.12f),
                        Color.withAlpha(color, alpha * 0.20f),
                        Color.withAlpha(color, alpha * 0.34f),
                        Color.withAlpha(color, alpha * 0.20f),
                        Color.withAlpha(color, 0f)));
        canvas.restore();
    }

    /** 外圈 22° 日晕：一张径向渐变圆，内孔和外缘都留出很长的渐隐过渡。 */
    private static void drawHalo(Canvas canvas, float centerX, float centerY, float minDim,
                                 float perspectiveX, float perspectiveY, float intensity) {
        float outerRadius = minDim * HALO_FILL_RADIUS;
        Brush brush = Brush.radial(HALO_STOPS)
                .withRadius(0.5f, 0.5f)
                .withOpacity(intensity);
        canvas.save();
        canvas.translate(centerX, centerY);
        canvas.scale(perspectiveX, perspectiveY);
        canvas.fillCircle(0f, 0f, outerRadius, brush);
        canvas.restore();
    }

    /**
     * 径向色标：内透明区占 0.60 半径，光谱色带从 0.74 到 0.88，外透明区到 1.0。
     * 内缘和外缘各有 0.14/0.12 比例的渐隐距离，颜色略微向白色稀释；
     * 透明度最高只有 0.06 左右，避免彩环边缘突兀。
     */
    private static ColorStops createHaloStops() {
        int transparent = Color.withAlpha(0xFFFFFFFF, 0f);
        return ColorStops.builder()
                .add(0.600f, transparent)
                .add(0.740f, haloStop(0xFFFF7A7A, 0.055f))
                .add(0.780f, haloStop(0xFFFFE680, 0.060f))
                .add(0.810f, haloStop(0xFFA8EFB0, 0.060f))
                .add(0.840f, haloStop(0xFF8FE4F2, 0.055f))
                .add(0.860f, haloStop(0xFF8FA6FF, 0.050f))
                .add(0.880f, haloStop(0xFFBE9CFF, 0.040f))
                .add(1.000f, transparent)
                .build();
    }

    private static int haloStop(int color, float alpha) {
        int pale = Color.lerp(color, 0xFFFFFFFF, 0.35f);
        return Color.withAlpha(pale, alpha);
    }

    /** 只在太阳附近展开的细放射星芒。 */
    private static void drawStarRays(Canvas canvas, float sourceX, float sourceY, float minDim,
                                     float rotation, float perspectiveX, float perspectiveY,
                                     float intensity) {
        float fullTurn = (float) (Math.PI * 2.0);
        for (int i = 0; i < STAR_RAY_COUNT; i++) {
            float lengthWave = 0.5f + 0.5f * (float) Math.sin(i * 1.71f + 0.5f);
            float widthWave = 0.5f + 0.5f * (float) Math.sin(i * 4.13f + 1.7f);
            float alphaWave = 0.5f + 0.5f * (float) Math.sin(i * 2.37f + 2.4f);
            float angle = (i + 0.5f) * fullTurn / STAR_RAY_COUNT
                    + 0.04f * (float) Math.sin(i * 5.1f);
            float length = minDim * (STAR_MIN_LENGTH + STAR_LENGTH_SPAN * lengthWave);
            float nearHalfWidth = minDim * (STAR_MIN_WIDTH + STAR_WIDTH_SPAN * widthWave);
            float alpha = STAR_MIN_ALPHA + STAR_ALPHA_SPAN * alphaWave;

            // 外层较宽的淡光负责柔和的体积感，内层细芒负责星芒的锐度。
            drawStarRay(canvas, sourceX, sourceY, angle, length,
                    nearHalfWidth * 2.6f, nearHalfWidth * 0.55f,
                    alpha * 0.09f * intensity, rotation,
                    perspectiveX, perspectiveY, STAR_COLOR);
            drawStarRay(canvas, sourceX, sourceY, angle, length,
                    nearHalfWidth, nearHalfWidth * 0.12f,
                    alpha * intensity, rotation,
                    perspectiveX, perspectiveY, STAR_COLOR);
        }
    }

    /**
     * 单条星芒：横截面中心亮、两边透明，沿长度方向衰减到零；
     * 使用左右两个软边四边形，不会出现矩形光束的硬边。
     */
    private static void drawStarRay(Canvas canvas, float sourceX, float sourceY,
                                    float baseAngle, float length, float nearHalfWidth,
                                    float farHalfWidth, float nearAlpha, float rotation,
                                    float perspectiveX, float perspectiveY, int color) {
        if (nearAlpha <= 0.0005f || length <= 0.1f) {
            return;
        }
        float angle = baseAngle + rotation;
        float directionX = (float) Math.cos(angle);
        float directionY = (float) Math.sin(angle);
        float perpendicularX = -directionY;
        float perpendicularY = directionX;
        float farX = directionX * length;
        float farY = directionY * length;

        float nearLeftX = sourceX + (-perpendicularX * nearHalfWidth) * perspectiveX;
        float nearLeftY = sourceY + (-perpendicularY * nearHalfWidth) * perspectiveY;
        float nearRightX = sourceX + (perpendicularX * nearHalfWidth) * perspectiveX;
        float nearRightY = sourceY + (perpendicularY * nearHalfWidth) * perspectiveY;
        float farCenterX = sourceX + farX * perspectiveX;
        float farCenterY = sourceY + farY * perspectiveY;
        float farLeftX = sourceX + (farX - perpendicularX * farHalfWidth) * perspectiveX;
        float farLeftY = sourceY + (farY - perpendicularY * farHalfWidth) * perspectiveY;
        float farRightX = sourceX + (farX + perpendicularX * farHalfWidth) * perspectiveX;
        float farRightY = sourceY + (farY + perpendicularY * farHalfWidth) * perspectiveY;

        int center = Color.withAlpha(color, clamp01(nearAlpha));
        int transparent = Color.withAlpha(color, 0f);
        float centerX = sourceX;
        float centerY = sourceY;
        canvas.fillQuad(nearLeftX, nearLeftY, farLeftX, farLeftY,
                farCenterX, farCenterY, centerX, centerY,
                transparent, transparent, transparent, center);
        canvas.fillQuad(centerX, centerY, farCenterX, farCenterY,
                farRightX, farRightY, nearRightX, nearRightY,
                center, transparent, transparent, transparent);
    }

    private static float lerp(float from, float to, float t) {
        return from + (to - from) * t;
    }

    private static float smoothstep01(float value) {
        float t = clamp01(value);
        return t * t * (3f - 2f * t);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}

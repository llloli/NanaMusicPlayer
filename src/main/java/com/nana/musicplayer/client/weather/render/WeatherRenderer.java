package com.nana.musicplayer.client.weather.render;

import com.nana.musicplayer.client.weather.WeatherChannels;
import com.nana.musicplayer.client.weather.SnowCover;
import com.nana.musicplayer.client.weather.WeatherContainer;
import com.nana.musicplayer.client.weather.WeatherEffect;
import com.nana.musicplayer.client.weather.WeatherEngine;
import com.nana.musicplayer.client.weather.WeatherParticle;
import com.nana.musicplayer.client.weather.WeatherParticleKind;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.Radii;

import java.util.List;

/**
 * 天气模块自己的渲染器。
 *
 * <p>这里全部使用自研的天气绘制：场景层依次绘制体积云、晴天白天太阳星芒/日晕和镜头光晕、压暗层、
 * 主界面底边雪带和场景层雷电；前景层绘制容器积雪、容器消失后下落的雪块、雨丝、雪点和
 * 屏幕水痕。底边雪带留在场景层，所以不会盖住底部的播放控制栏。不调用 Lumina 自带的
 * 特效/粒子类；场景层和前景层共用同一个引擎，渲染职责按 {@code renderScene} /
 * {@code renderOverlay} 分开。</p>
 */
public final class WeatherRenderer {
    public void renderScene(Canvas canvas, WeatherEngine engine) {
        float width = engine.width();
        float height = engine.height();
        if (width <= 0f || height <= 0f) {
            return;
        }
        for (WeatherEffect effect : engine.effects()) {
            effect.renderSceneUnderlay(canvas, engine);
        }

        WeatherChannels channels = engine.channels();
        float dim = channels.dimWeight();
        if (dim > 0.001f) {
            canvas.fillRect(0f, 0f, width, height,
                    Color.withAlpha(0xFF182330, 0.13f * dim));
        }
        drawBottomSnow(canvas, engine);
        for (WeatherEffect effect : engine.effects()) {
            effect.renderScene(canvas, engine);
        }
    }

    public void renderOverlay(Canvas canvas, WeatherEngine engine) {
        WeatherChannels channels = engine.channels();
        float rainWeight = channels.rainWeight();
        float snowWeight = channels.snowWeight();

        drawSnowDeposits(canvas, engine);
        drawFallingSnow(canvas);

        for (WeatherParticle p : engine.particles().particles()) {
            if (p.kind == WeatherParticleKind.RAIN && rainWeight > 0.001f) {
                drawRain(canvas, p, rainWeight);
            } else if (p.kind == WeatherParticleKind.SNOW && snowWeight > 0.001f) {
                drawSnow(canvas, p, snowWeight);
            }
        }
        for (WeatherEffect effect : engine.effects()) {
            effect.renderOverlay(canvas, engine);
        }
    }

    /**
     * 在带 deposit 标签的容器顶面绘制积雪。数据是 4px 高度格，先横向平滑，再按 1px
     * 采样绘制柔和起伏的雪面；厚度不做两端渐收，底边沿 {@link WeatherContainer#topAtX}
     * 贴着圆角走，让雪层包住圆角，而不是形成一条斜边。
     */
    private static void drawSnowDeposits(Canvas canvas, WeatherEngine engine) {
        for (WeatherContainer container : engine.containers().all()) {
            float width = container.width();
            if (width <= 0f) {
                continue;
            }
            float[] raw = container.depositHeights("snow");
            if (raw == null || raw.length == 0) {
                continue;
            }
            boolean any = false;
            for (float h : raw) {
                if (h > 0.05f) {
                    any = true;
                    break;
                }
            }
            if (!any) {
                continue;
            }

            float[] heights = smoothDeposit(raw);
            float cellWidth = Math.max(1f, container.depositCellWidth("snow"));
            int topColor = 0xFFFDFEFF;
            int bottomColor = 0xFFDEE9FA;

            int segments = Math.max(1, (int) Math.ceil(width));
            float previousX = 0f;
            float previousHeight = sampleSnowHeight(heights, cellWidth, 0f);
            for (int i = 1; i <= segments; i++) {
                float localX = Math.min(width, i);
                float currentHeight = sampleSnowHeight(heights, cellWidth, localX);
                if (previousHeight > 0.05f || currentHeight > 0.05f) {
                    float x0 = container.x() + previousX;
                    float x1 = container.x() + localX;
                    float base0 = container.topAtX(x0);
                    float base1 = container.topAtX(x1);
                    canvas.fillQuad(x0, base0 - previousHeight, x1, base1 - currentHeight,
                            x1, base1, x0, base0,
                            topColor, topColor, bottomColor, bottomColor);
                }
                previousX = localX;
                previousHeight = currentHeight;
            }
        }
    }

    /** 主界面底边的积雪带，绘制在场景层，底边跟随窗口下沿，向上做平滑的厚度轮廓。 */
    private static void drawBottomSnow(Canvas canvas, WeatherEngine engine) {
        float width = engine.width();
        float height = engine.height();
        if (width <= 1f || height <= 1f || !SnowCover.get().hasBottomSnow()) {
            return;
        }
        float[] raw = SnowCover.get().bottomHeights(width);
        if (raw == null || raw.length == 0) {
            return;
        }
        boolean any = false;
        for (float h : raw) {
            if (h > 0.05f) {
                any = true;
                break;
            }
        }
        if (!any) {
            return;
        }

        float[] heights = smoothDeposit(raw);
        float cellWidth = Math.max(1f, SnowCover.get().bottomCellWidth());
        int topColor = 0xFFFDFEFF;
        int bottomColor = 0xFFD8E6F7;

        float step = 4f;
        int segments = Math.max(1, (int) Math.ceil(width / step));
        float previousX = 0f;
        float previousHeight = sampleSnowHeight(heights, cellWidth, 0f);
        for (int i = 1; i <= segments; i++) {
            float currentX = Math.min(width, i * step);
            float currentHeight = sampleSnowHeight(heights, cellWidth, currentX);
            if (previousHeight > 0.05f || currentHeight > 0.05f) {
                canvas.fillQuad(previousX, height - previousHeight,
                        currentX, height - currentHeight,
                        currentX, height, previousX, height,
                        topColor, topColor, bottomColor, bottomColor);
            }
            previousX = currentX;
            previousHeight = currentHeight;
        }
    }

    /** 从平滑后的高度格线性采样：高度格记录的是每个小格中心的高度。 */
    private static float sampleSnowHeight(float[] heights, float cellWidth, float x) {
        if (heights.length == 0) {
            return 0f;
        }
        float position = x / cellWidth - 0.5f;
        int index = (int) Math.floor(position);
        float fraction = position - index;
        int left = Math.max(0, Math.min(heights.length - 1, index));
        int right = Math.max(0, Math.min(heights.length - 1, index + 1));
        return heights[left] + (heights[right] - heights[left]) * fraction;
    }

    /** 容器消失后从顶部掉下来的雪块；按当前时间用重力公式计算位置，逐帧平滑下落。 */
    private static void drawFallingSnow(Canvas canvas) {
        List<SnowCover.FallingSnow> chunks = SnowCover.get().fallingSnow();
        if (chunks.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        int topColor = 0xFFFDFEFF;
        int bottomColor = 0xFFDCE8F8;
        for (SnowCover.FallingSnow chunk : chunks) {
            if (now >= chunk.landAtNanos) {
                continue;
            }
            float radius = Math.min(chunk.width, chunk.height) * 0.5f;
            canvas.fillRoundRect(chunk.x - chunk.width * 0.5f, chunk.topY(now),
                    chunk.width, chunk.height, Radii.all(radius),
                    Brush.vertical(topColor, bottomColor));
        }
    }

    private static float[] smoothDeposit(float[] source) {
        float[] result = new float[source.length];
        float[] kernel = {1f, 4f, 6f, 4f, 1f};
        for (int i = 0; i < source.length; i++) {
            float sum = 0f;
            float weightSum = 0f;
            for (int k = -2; k <= 2; k++) {
                int index = Math.max(0, Math.min(source.length - 1, i + k));
                float weight = kernel[k + 2];
                sum += source[index] * weight;
                weightSum += weight;
            }
            result[i] = sum / weightSum;
        }
        return result;
    }

    private static void drawRain(Canvas canvas, WeatherParticle p, float weight) {
        float alpha = Math.max(0f, Math.min(1f, p.alpha * weight));
        if (alpha <= 0.002f) {
            return;
        }
        int color = Color.withAlpha(p.color, alpha);
        float tail = 0.02f;
        canvas.drawLine(p.x - p.vx * tail, p.y - p.vy * tail, p.x, p.y,
                Math.max(0.35f, p.size), color);
    }

    private static void drawSnow(Canvas canvas, WeatherParticle p, float weight) {
        float alpha = Math.max(0f, Math.min(1f, p.alpha * weight));
        if (alpha <= 0.002f) {
            return;
        }
        int color = Color.withAlpha(p.color, alpha);
        int edge = Color.withAlpha(p.color, 0f);
        canvas.fillCircle(p.x, p.y, Math.max(0.5f, p.size),
                Brush.radial(0.5f, 0.5f, 0.5f, color, edge));
    }

}

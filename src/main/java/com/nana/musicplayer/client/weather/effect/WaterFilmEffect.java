package com.nana.musicplayer.client.weather.effect;

import com.nana.musicplayer.client.weather.WeatherEffect;
import com.nana.musicplayer.client.weather.WeatherEngine;
import com.nana.musicplayer.client.weather.render.WaterFilmRenderer;
import io.github.ssbaxys.lumina.neoforge.ShaderQuadCanvas;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.TextureRef;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 屏幕水痕效果。
 *
 * <p>水痕不再在 Java 中逐颗水珠推进和绘制。雨滴场按屏幕网格在片元着色器中生成：
 * 两层受重力影响、上窄下宽的静态水珠，按行分布的动态水滴，以及独立网格中的细长
 * 水流。动态水滴用锯齿波驱动“缓慢积累粘滞—快速滑落”，拖尾随头部滑出窗口后再复位；
 * 长水流沿玻璃蜿蜒，带向下移动的粗细脉冲，部分带珠状节。高度场通过有限差分得到
 * 法线，用于背景折射、边缘光和高光；拖尾和水流按 Mipmap LOD 采样背景，实现低成本
 * 的模糊。</p>
 *
 * <p>每次打开主界面都会创建新的天气引擎和本效果，因此 {@link #seed} 每次不同，
 * 整个水珠分布也会重新随机；界面缩放导致的图层重建不会更换种子。</p>
 */
public final class WaterFilmEffect implements WeatherEffect {
    private final float seed = ThreadLocalRandom.current().nextFloat();
    private float time;

    @Override
    public String id() {
        return "waterfilm";
    }

    @Override
    public void update(WeatherEngine engine, float dt) {
        if (dt <= 0f) {
            return;
        }
        if (engine.channels().waterFilmWeight() <= 0.001f) {
            time = 0f;
            return;
        }
        time += dt;
    }

    @Override
    public void renderOverlay(Canvas canvas, WeatherEngine engine) {
        float film = engine.channels().waterFilmWeight();
        if (film <= 0.001f) {
            return;
        }
        if (!(canvas instanceof ShaderQuadCanvas target) || !WaterFilmRenderer.available()) {
            return;
        }
        TextureRef frame = target.captureEffectFrame();
        if (frame == null) {
            return;
        }
        WaterFilmRenderer.render(target, frame, time, film, seed,
                engine.width(), engine.height());
    }
}

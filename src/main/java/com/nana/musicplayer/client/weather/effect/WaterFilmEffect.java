package com.nana.musicplayer.client.weather.effect;

import com.nana.musicplayer.client.weather.WeatherEffect;
import com.nana.musicplayer.client.weather.WeatherEngine;
import com.nana.musicplayer.client.weather.render.WaterFilmRenderer;
import com.nana.musicplayer.client.weather.water.WaterFilmSimulation;
import io.github.ssbaxys.lumina.neoforge.ShaderQuadCanvas;
import io.github.ssbaxys.lumina.render.Canvas;
import net.minecraft.client.Minecraft;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 屏幕玻璃水珠效果。
 *
 * <p>效果分为镜头水滴与玻璃水滴两套独立模拟，都由 SDF 粒子状态驱动 GPU 高度场：
 * 镜头水滴负责大量微珠和少量大透镜水滴，并带景深模糊；玻璃水滴负责附着、融合、
 * 重力滑落、湿润水痕和随时间衰减。两种水滴都会发生质量融合。每帧先分别生成镜头/
 * 玻璃高度场，再按玻璃→镜头的顺序合成光学结果，最后在窗口圆角内完成最终合成。</p>
 *
 * <p>每次打开主界面都会创建新的天气引擎和本效果，因此 {@link #simulation} 的
 * 随机种子每次不同；界面缩放导致的图层重建不会更换模拟状态。水珠目标数量按主画面
 * 实际像素面积缩放，4K 下会提高固定水珠密度。玻璃层还包含更小更薄的静态装饰水珠，
 * 它们不会下落，只会被滑动水滴吸收；雨天只给背景层叠加薄雾，标题栏与主内容 UI
 * 在雾气之后绘制，保持清晰；滑动水滴经过的宽路径会擦除经过位置的背景模糊。</p>
 */
public final class WaterFilmEffect implements WeatherEffect {
    private final WaterFilmSimulation simulation =
            new WaterFilmSimulation(ThreadLocalRandom.current().nextLong());

    @Override
    public String id() {
        return "waterfilm";
    }

    @Override
    public void update(WeatherEngine engine, float dt) {
        if (dt <= 0f || engine.channels().waterFilmWeight() <= 0.001f) {
            return;
        }
        float aspect = screenAspect(engine);
        if (aspect > 0.05f) {
            updateResolution(engine);
            simulation.update(dt, aspect);
        }
    }

    /** 用主画面实际像素数决定水珠目标数量，4K 下自动提高固定水珠密度。 */
    private void updateResolution(WeatherEngine engine) {
        try {
            var main = Minecraft.getInstance().getMainRenderTarget();
            if (main != null && main.width > 0 && main.height > 0) {
                simulation.setResolution(main.width, main.height);
                return;
            }
        } catch (Throwable ignored) {
            // 无客户端渲染目标时退回窗口逻辑尺寸。
        }
        simulation.setResolution((int) engine.width(), (int) engine.height());
    }

    @Override
    public void renderSceneUnderlay(Canvas canvas, WeatherEngine engine) {
        // 雾气只覆盖背景层：在云、压暗层、主内容和标题栏之前绘制，UI 保持清晰。
        float film = engine.channels().waterFilmWeight();
        if (film <= 0.001f) {
            return;
        }
        if (!(canvas instanceof ShaderQuadCanvas target) || !WaterFilmRenderer.available()) {
            return;
        }
        if (!simulation.initialized()) {
            return;
        }
        WaterFilmRenderer.renderFog(target, simulation, film, engine.width(), engine.height());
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
        if (!simulation.initialized()) {
            return;
        }
        WaterFilmRenderer.render(target, simulation, film, engine.width(), engine.height());
    }

    /**
     * 用主画面宽高比驱动屏幕空间模拟，和 GPU 高度场 FBO 的分辨率保持一致；
     * 主画面尚未创建时退回天气窗口比例。
     */
    private static float screenAspect(WeatherEngine engine) {
        try {
            var main = Minecraft.getInstance().getMainRenderTarget();
            if (main != null && main.width > 0 && main.height > 0) {
                return (float) main.width / main.height;
            }
        } catch (Throwable ignored) {
            // 无客户端渲染目标时继续使用窗口比例。
        }
        float height = Math.max(1f, engine.height());
        return engine.width() / height;
    }
}

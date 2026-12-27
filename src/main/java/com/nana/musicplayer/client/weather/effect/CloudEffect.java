package com.nana.musicplayer.client.weather.effect;

import com.nana.musicplayer.client.weather.WeatherChannels;
import com.nana.musicplayer.client.weather.WeatherEffect;
import com.nana.musicplayer.client.weather.WeatherEngine;
import com.nana.musicplayer.client.weather.render.VolumetricCloudRenderer;
import io.github.ssbaxys.lumina.render.Canvas;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 体积云效果。
 *
 * <p>云层使用片元着色器在三维噪声纹理中做体积积分，随机铺满整个窗口。晴天薄云和阴天厚云
 * 仍由天气通道的权重交叉淡化；晴天使用暖白受光和冷蓝灰阴影的体积云配色，阴雨雪云保持各自
 * 调色板，夜晚晴天再压成较亮的银蓝灰色月光云。云的颜色、覆盖度、厚度和动画都由
 * {@link VolumetricCloudRenderer} 使用当前权重与昼夜程度计算，不再维护二维云粒子。</p>
 */
public final class CloudEffect implements WeatherEffect {
    private final float offsetX;
    private final float offsetY;
    private final float offsetZ;
    private float time;

    public CloudEffect() {
        // 每次重新创建天气引擎（关闭后再次打开界面）都换一个云场相位，避免每次打开看到同一片云。
        ThreadLocalRandom random = ThreadLocalRandom.current();
        offsetX = random.nextFloat();
        offsetY = random.nextFloat();
        offsetZ = random.nextFloat();
    }

    @Override
    public String id() {
        return "cloud";
    }

    @Override
    public void update(WeatherEngine engine, float dt) {
        time += Math.max(0f, dt);
    }

    @Override
    public void renderSceneUnderlay(Canvas canvas, WeatherEngine engine) {
        float width = engine.width();
        float height = engine.height();
        if (width <= 1f || height <= 1f) {
            return;
        }
        WeatherChannels channels = engine.channels();
        float clear = channels.clearCloudWeight();
        float overcast = channels.overcastCloudWeight();
        if (clear <= 0.001f && overcast <= 0.001f) {
            return;
        }
        // 用降雪权重占阴云权重的比例决定云层偏白程度；阴天无降水时保持雨天云色。
        float snowMix = overcast <= 0.001f ? 0f : channels.snowWeight() / overcast;
        snowMix = Math.max(0f, Math.min(1f, snowMix));
        VolumetricCloudRenderer.render(canvas, 0f, 0f, width, height,
                time, clear, overcast, snowMix, engine.lightning().flash(),
                channels.nightFactor(), channels.windWeight(),
                offsetX, offsetY, offsetZ);
    }
}

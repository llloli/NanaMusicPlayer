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
 * <p>云层使用片元着色器，从云底下方仰视水平云层，对四通道三维噪声密度场做有厚度的 raymarching：Perlin 梯度 fBm 提供
 * 云团大形，Worley 云泡和额外 3D Worley 提供蓬松结构与内部空洞，高频梯度噪声负责细节和
 * 边缘侵蚀；沿太阳方向做多步自阴影，并用 Henyey-Greenstein 前向散射和薄边银光模拟逆光云缘。
 * 风场由整体风向、局部旋转摆动、不同尺度的不同移速和缓慢的覆盖率变化共同驱动。晴天薄云和
 * 阴天厚云仍由天气通道的权重交叉淡化；夜晚晴天会切换到较亮的银蓝灰色月光云。颜色、覆盖度、
 * 厚度和动画都由 {@link VolumetricCloudRenderer} 使用当前权重与昼夜程度计算，不再维护二维云粒子。</p>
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

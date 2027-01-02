package com.nana.musicplayer.client.weather;

import com.nana.musicplayer.client.weather.effect.CloudEffect;
import com.nana.musicplayer.client.weather.effect.LightningEffect;
import com.nana.musicplayer.client.weather.effect.PrecipitationEffect;
import com.nana.musicplayer.client.weather.effect.SunFlareEffect;
import com.nana.musicplayer.client.weather.effect.WaterFilmEffect;
import com.nana.musicplayer.client.weather.render.WeatherRenderer;
import io.github.ssbaxys.lumina.render.Canvas;

import java.util.ArrayList;
import java.util.List;

/**
 * 天气引擎：读取/通道层与绘制层之间的核心。
 *
 * <p>引擎不依赖 Minecraft 和 Lumina 控件，只通过 {@link WeatherSensor} 的
 * {@link WeatherReading} 和目标强度驱动。物理按固定步长推进，渲染由两个自绘图层调用。</p>
 */
public final class WeatherEngine {
    private static final float FIXED_STEP = 1f / 60f;
    private static final int MAX_STEPS = 4;

    private final WeatherChannels channels = new WeatherChannels();
    private final WeatherParticleSystem particles = new WeatherParticleSystem();
    private final WindField wind = new WindField();
    private final WeatherContainerRegistry containers = new WeatherContainerRegistry();
    private final List<WeatherEffect> effects = new ArrayList<>();
    private final WeatherRenderer renderer = new WeatherRenderer();
    private final LightningEffect lightning;

    private float width;
    private float height;
    private float accumulator;

    public WeatherEngine() {
        // 水痕雾气要作为最底层背景处理器：先给背景加雾，再让云/日光/压暗和主内容绘制在上层。
        effects.add(new WaterFilmEffect());
        effects.add(new CloudEffect());
        effects.add(new SunFlareEffect());
        effects.add(new PrecipitationEffect("rain", WeatherParticleKind.RAIN));
        effects.add(new PrecipitationEffect("snow", WeatherParticleKind.SNOW));
        lightning = new LightningEffect();
        effects.add(lightning);
    }

    public void initialize(WeatherTargets targets, boolean enabled) {
        channels.initialize(targets, enabled);
    }

    public void setTargets(WeatherTargets targets) {
        channels.setTargets(targets);
    }

    public void setEnabled(boolean enabled) {
        channels.setEnabled(enabled);
    }

    public void resize(float width, float height) {
        this.width = Math.max(0f, width);
        this.height = Math.max(0f, height);
    }

    /** 用固定步长推进物理；帧差过大时丢弃余量，避免切回窗口后一次补几百步。 */
    public void tick(float frameDt) {
        if (frameDt <= 0f) {
            return;
        }
        accumulator = Math.min(0.1f, accumulator + frameDt);
        int steps = 0;
        while (accumulator >= FIXED_STEP && steps < MAX_STEPS) {
            simulate(FIXED_STEP);
            accumulator -= FIXED_STEP;
            steps++;
        }
        if (steps == MAX_STEPS) {
            accumulator = 0f;
        }
    }

    private void simulate(float dt) {
        channels.tick(dt);
        wind.update(dt, channels.windWeight());
        for (WeatherEffect effect : effects) {
            effect.update(this, dt);
        }
        particles.update(this, dt);
    }

    public void renderScene(Canvas canvas) {
        renderer.renderScene(canvas, this);
    }

    public void renderOverlay(Canvas canvas) {
        renderer.renderOverlay(canvas, this);
    }

    public WeatherChannels channels() {
        return channels;
    }

    public WeatherParticleSystem particles() {
        return particles;
    }

    public WindField wind() {
        return wind;
    }

    public WeatherContainerRegistry containers() {
        return containers;
    }

    public List<WeatherEffect> effects() {
        return effects;
    }

    public LightningEffect lightning() {
        return lightning;
    }

    public float width() {
        return width;
    }

    public float height() {
        return height;
    }

    /** 场景层当前是否有可绘制内容（背景薄雾、云、晴天白天太阳星芒/日晕和镜头光晕、压暗、底边积雪、落雷；都在主界面之下）。 */
    public boolean hasSceneContent() {
        WeatherChannels c = channels;
        return c.waterFilmWeight() > 0.001f
                || c.clearCloudWeight() > 0.001f
                || c.overcastCloudWeight() > 0.001f
                || c.dimWeight() > 0.001f
                || c.lightningWeight() > 0.001f
                || lightning.active()
                || (c.master() > 0.001f && SnowCover.get().hasBottomSnow());
    }

    /** 前景层当前是否有可绘制内容（雨雪、水痕、容器顶积雪和下落雪块）。 */
    public boolean hasOverlayContent() {
        WeatherChannels c = channels;
        return c.rainWeight() > 0.001f
                || c.snowWeight() > 0.001f
                || c.waterFilmWeight() > 0.001f
                || (c.master() > 0.001f
                && (containers.hasAnyDeposit() || SnowCover.get().hasFallingSnow()));
    }
}

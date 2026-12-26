package com.nana.musicplayer.client.weather.effect;

import com.nana.musicplayer.client.weather.WeatherEffect;
import com.nana.musicplayer.client.weather.WeatherEngine;
import com.nana.musicplayer.client.weather.WeatherParticle;
import com.nana.musicplayer.client.weather.WeatherParticleKind;

import java.util.Random;

/**
 * 雨/雪共用的降水发射器。降水只负责产生粒子；重力、风场、容器碰撞由粒子系统处理。
 *
 * <p>当前是骨架阶段的简洁雨丝/雪点，颜色、尺寸和发射密度都保持在低频占位级别。
 * 后续风场阵风、水花、屏幕水痕和更真实的体积表现都由对应效果模块逐步接入。</p>
 */
public final class PrecipitationEffect implements WeatherEffect {
    private final String id;
    private final WeatherParticleKind kind;
    private final Random random = new Random();
    private float accumulator;

    public PrecipitationEffect(String id, WeatherParticleKind kind) {
        this.id = id;
        this.kind = kind;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public void update(WeatherEngine engine, float dt) {
        if (dt <= 0f) {
            return;
        }
        float width = engine.width();
        if (width <= 1f) {
            return;
        }
        boolean rain = kind == WeatherParticleKind.RAIN;
        // 雨量使用包含雷暴增益的强度：下雨且打雷时发射率和粒子上限都提高 30%。
        float weight = rain
                ? engine.channels().rainAmount()
                : engine.channels().snowWeight();
        if (weight <= 0.0005f) {
            return;
        }

        float ratePerSecond = width * (rain ? 1.50f : 0.035f) * weight;
        // 每个固定步最多补充 3 颗；雷暴时同样放大这个每步上限，
        // 否则发射率已经提高也容易被这里卡住，雨量 +30% 就体现不出来。
        float burstLimit = rain ? 10f * engine.channels().rainAmountBoost() : 10f;
        accumulator = Math.min(burstLimit, accumulator + ratePerSecond * dt);
        int maximum = rain
                ? Math.round(1000f * engine.channels().rainAmountBoost())
                : 220;
        int count = engine.particles().count(kind);

        while (accumulator >= 1f) {
            accumulator -= 1f;
            if (count >= maximum) {
                break;
            }
            engine.particles().add(spawn(engine));
            count++;
        }
    }

    private WeatherParticle spawn(WeatherEngine engine) {
        float width = engine.width();
        WeatherParticle p = new WeatherParticle();
        p.kind = kind;
        p.effectId = id;
        p.x = -4f + random.nextFloat() * (width + 8f);
        p.y = -4f;
        if (kind == WeatherParticleKind.RAIN) {
            p.size = 0.65f + random.nextFloat() * 0.55f;
            p.vx = (random.nextFloat() - 0.5f) * 8f;
            // 雨滴下落比初版更快：初始速度和重力都提高，雨丝拖尾也会随速度变长。
            p.vy = 250f + random.nextFloat() * 800f;
            p.gravity = 800f;
            p.drag = 0.10f;
            p.windFactor = 0.95f;
            p.restitution = 0.18f;
            p.friction = 0.35f;
            p.alpha = 0.25f + random.nextFloat() * 0.18f;
            p.color = 0xFFC6CBD1;
            p.life = 8f;
        } else {
            p.size = 0.7f + random.nextFloat() * 1.25f;
            p.vx = (random.nextFloat() - 0.5f) * 6f;
            p.vy = 8f + random.nextFloat() * 16f;
            p.gravity = 8f;
            p.drag = 0.35f;
            p.windFactor = 0.18f;
            p.restitution = 0.04f;
            p.friction = 0.20f;
            p.alpha = 0.76f + random.nextFloat() * 0.18f;
            p.color = 0xFFFFFFFF;
            p.life = 25f;
        }
        p.seed = random.nextInt();
        return p;
    }

    @Override
    public boolean supportsDeposit() {
        return kind == WeatherParticleKind.SNOW;
    }

    @Override
    public boolean selfStacking() {
        return kind == WeatherParticleKind.SNOW;
    }
}

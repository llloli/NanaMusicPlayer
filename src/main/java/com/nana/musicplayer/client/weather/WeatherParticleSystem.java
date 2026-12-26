package com.nana.musicplayer.client.weather;

import java.util.ArrayList;
import java.util.List;

/**
 * 自研天气粒子系统。
 *
 * <p>这里只处理粒子积分、风场、简单容器碰撞和越界清理；发射规则由效果模块负责。
 * 雨雪粒子的碰撞使用上一帧位置做顶端/侧面判断，避免高速粒子直接穿过容器。</p>
 */
public final class WeatherParticleSystem {
    private final List<WeatherParticle> particles = new ArrayList<>();

    public List<WeatherParticle> particles() {
        return particles;
    }

    public void add(WeatherParticle particle) {
        particles.add(particle);
    }

    public int size() {
        return particles.size();
    }

    public int count(WeatherParticleKind kind) {
        int count = 0;
        for (WeatherParticle particle : particles) {
            if (particle.kind == kind) {
                count++;
            }
        }
        return count;
    }

    public void clear() {
        particles.clear();
    }

    public void update(WeatherEngine engine, float dt) {
        float width = engine.width();
        float height = engine.height();
        List<WeatherContainer> containers = engine.containers().all();
        WindField wind = engine.wind();

        for (int i = particles.size() - 1; i >= 0; i--) {
            WeatherParticle p = particles.get(i);
            float previousX = p.x;
            float previousY = p.y;

            if (p.life > 0f) {
                p.age += dt;
            }

            p.vy += p.gravity * dt;
            if (p.windFactor != 0f) {
                p.vx += wind.accelerationX() * p.windFactor * dt;
                p.vy += wind.accelerationY() * p.windFactor * dt;
            }
            if (p.drag > 0f) {
                float keep = (float) Math.exp(-p.drag * dt);
                p.vx *= keep;
                p.vy *= keep;
            }
            p.x += p.vx * dt;
            p.y += p.vy * dt;

            if (p.collide) {
                collide(p, previousX, previousY, containers);
            }

            // 雪花落到主界面底边时沉入底边积雪，不再继续飞出画面。
            if (p.kind == WeatherParticleKind.SNOW && height > 1f
                    && p.vy > 0f && p.y + p.size >= height) {
                if (p.x >= 0f && p.x <= width) {
                    SnowCover.get().depositBottom(width, p.x,
                            SnowCover.BOTTOM_DEPOSIT_PER_HIT);
                }
                particles.remove(i);
                continue;
            }

            // 雨滴落到主界面底边时像撞到容器顶面一样反弹，不额外绘制水花；会冲掉该处一层底雪。
            if (p.kind == WeatherParticleKind.RAIN && height > 1f
                    && p.vy > 0f && p.y + p.size >= height) {
                if (p.x >= 0f && p.x <= width) {
                    SnowCover.get().erodeBottom(width, p.x, SnowCover.RAIN_EROSION_PER_HIT);
                }
                p.y = height - p.size;
                p.vy = -p.vy * p.restitution;
                p.vx *= (1f - Math.max(0f, Math.min(1f, p.friction)));
                limitRainBounceLife(p);
            }

            if (p.y - p.size > height + 60f
                    || p.x + p.size < -100f || p.x - p.size > width + 100f) {
                particles.remove(i);
                continue;
            }

            if (p.age >= p.life) {
                particles.remove(i);
            }
        }
    }

    /**
     * 简单轴对齐碰撞：满容器四边反弹，{@code weather-top} 容器只处理顶面。
     * 速度使用上一帧位置判断进入方向；后续需要圆角/连续碰撞时替换这里即可。
     */
    private void collide(WeatherParticle p, float previousX, float previousY,
                         List<WeatherContainer> containers) {
        float radius = Math.max(0f, p.size);
        for (WeatherContainer container : containers) {
            float left = container.left();
            float top = container.top();
            float right = container.right();
            float bottom = container.bottom();
            boolean horizontalOverlap = p.x + radius > left && p.x - radius < right;

            float topAtParticle = container.topAtX(p.x);
            if (horizontalOverlap && p.x >= left && p.x <= right && p.vy > 0f
                    && previousY + radius <= topAtParticle + 0.01f
                    && p.y + radius >= topAtParticle) {
                if (p.kind == WeatherParticleKind.SNOW && container.allowsDeposit(p.effectId)) {
                    container.deposit(p.effectId, p.x - left,
                            SnowCover.CONTAINER_DEPOSIT_PER_HIT, true);
                    // 落雪黏在顶面后结束，不再反复弹跳重复加厚。
                    p.life = Math.min(p.life, p.age);
                } else if (p.kind == WeatherParticleKind.RAIN) {
                    // 雨滴撞到容器顶面时冲掉该处的顶雪。
                    SnowCover.get().erodeContainer(container.id(), container.width(),
                            p.x - left, SnowCover.RAIN_EROSION_PER_HIT);
                }
                p.y = topAtParticle - radius;
                p.vy = -p.vy * p.restitution;
                p.vx *= (1f - Math.max(0f, Math.min(1f, p.friction)));
                limitRainBounceLife(p);
                return;
            }
            if (container.topOnly()) {
                continue;
            }

            boolean verticalOverlap = p.y + radius > top && p.y - radius < bottom;
            if (verticalOverlap && p.vx > 0f
                    && previousX + radius <= left + 0.01f
                    && p.x + radius >= left) {
                p.x = left - radius;
                p.vx = -p.vx * p.restitution;
                p.vy *= (1f - Math.max(0f, Math.min(1f, p.friction)));
                limitRainBounceLife(p);
                return;
            }
            if (verticalOverlap && p.vx < 0f
                    && previousX - radius >= right - 0.01f
                    && p.x - radius <= right) {
                p.x = right + radius;
                p.vx = -p.vx * p.restitution;
                p.vy *= (1f - Math.max(0f, Math.min(1f, p.friction)));
                limitRainBounceLife(p);
                return;
            }
            if (horizontalOverlap && p.vy < 0f
                    && previousY - radius >= bottom - 0.01f
                    && p.y - radius <= bottom) {
                p.y = bottom + radius;
                p.vy = -p.vy * p.restitution;
                p.vx *= (1f - Math.max(0f, Math.min(1f, p.friction)));
                limitRainBounceLife(p);
                return;
            }
        }
    }

    /**
     * 雨滴反弹后只保留一小段寿命。墙面和底边反弹会把雨滴留在画面内，如果仍按
     * 8 秒寿命计算，很快就会达到雨粒子上限而停止发射，表现为雨一阵一阵。
     */
    private static void limitRainBounceLife(WeatherParticle p) {
        if (p.kind == WeatherParticleKind.RAIN) {
            p.life = Math.min(p.life, p.age + 0.7f);
        }
    }
}

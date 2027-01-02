package com.nana.musicplayer.client.weather.water;

/**
 * 两个玻璃水滴融合时的平滑过渡状态。
 *
 * <p>先按等效体积计算目标半径 {@code cbrt(rA^3 + rB^3)}，然后在若干帧内把较大水滴的
 * 半径/位置/速度过渡到目标值，并把较小水滴缩到 0 后移除。位置和速度按质量加权，
 * 所以融合时保留大部分运动惯性。当前等效体积采用完整球体近似；接触角修正留到后续
 * 调整系数时再引入。</p>
 */
final class GlassMerge {
    private final GlassDroplet absorber;
    private final GlassDroplet victim;
    private final float startAX;
    private final float startAY;
    private final float startBX;
    private final float startBY;
    private final float radiusA0;
    private final float radiusB0;
    private final float massA0;
    private final float massB0;
    private final float targetMass;
    private final float targetRadius;
    private final float duration;
    private final float drag;
    private final float gravity;

    private float targetX;
    private float targetY;
    private float targetVx;
    private float targetVy;
    private float elapsed;
    private boolean finished;

    GlassMerge(GlassDroplet a, GlassDroplet b, float gravity) {
        // 较大的水滴作为留存者，避免融合后位置/速度由小水滴主导。
        if (b.radius > a.radius) {
            GlassDroplet swap = a;
            a = b;
            b = swap;
        }
        this.absorber = a;
        this.victim = b;
        this.gravity = gravity;
        this.startAX = a.x;
        this.startAY = a.y;
        this.startBX = b.x;
        this.startBY = b.y;
        this.radiusA0 = a.radius;
        this.radiusB0 = b.radius;
        this.massA0 = a.mass;
        this.massB0 = b.mass;
        this.targetMass = a.mass + b.mass;
        this.targetRadius = (float) Math.cbrt(targetMass);
        this.duration = Math.min(0.30f, 0.12f + targetRadius * 8f);

        float total = Math.max(1e-8f, targetMass);
        this.targetX = (a.mass * a.x + b.mass * b.x) / total;
        this.targetY = (a.mass * a.y + b.mass * b.y) / total;
        this.targetVx = (a.mass * a.vx + b.mass * b.vx) / total;
        this.targetVy = (a.mass * a.vy + b.mass * b.vy) / total;
        this.drag = 1.05f + (a.surfaceTension * a.mass + b.surfaceTension * b.mass)
                / total * 0.7f;
        a.merging = true;
        b.merging = true;
    }

    /** 推进融合；返回 true 表示本步完成。 */
    boolean advance(float dt) {
        if (finished) {
            return true;
        }
        elapsed += dt;
        float progress = Math.min(1f, elapsed / duration);
        float ease = progress * progress * (3f - 2f * progress);

        targetVy += gravity * dt;
        float damping = (float) Math.exp(-drag * dt);
        targetVx *= damping;
        targetVy *= damping;
        targetX += targetVx * dt;
        targetY += targetVy * dt;

        absorber.x = startAX + (targetX - startAX) * ease;
        absorber.y = startAY + (targetY - startAY) * ease;
        victim.x = startBX + (targetX - startBX) * ease;
        victim.y = startBY + (targetY - startBY) * ease;
        absorber.radius = radiusA0 + (targetRadius - radiusA0) * ease;
        victim.radius = radiusB0 * (1f - ease);

        if (progress >= 1f) {
            finish();
            return true;
        }
        return false;
    }

    private void finish() {
        float total = Math.max(1e-8f, massA0 + massB0);
        absorber.radius = targetRadius;
        absorber.mass = targetMass;
        absorber.x = targetX;
        absorber.y = targetY;
        absorber.vx = targetVx;
        absorber.vy = targetVy;
        // 融合后的表面张力、钉扎阈值和扁率按参与融合的等效质量加权。
        absorber.surfaceTension = (absorber.surfaceTension * massA0
                + victim.surfaceTension * massB0) / total;
        absorber.pinRadius = (absorber.pinRadius * massA0
                + victim.pinRadius * massB0) / total;
        absorber.aspect = (absorber.aspect * massA0 + victim.aspect * massB0) / total;
        absorber.life = Math.max(absorber.life, victim.life);
        absorber.wobbleAmount = Math.min(0.30f,
                Math.max(absorber.wobbleAmount, victim.wobbleAmount) + 0.04f);
        absorber.lobeRadius = Math.max(absorber.lobeRadius, victim.lobeRadius);
        if (targetRadius > 0.006f) {
            absorber.lobeRadius = Math.max(absorber.lobeRadius, 0.34f);
        }
        absorber.sliding = absorber.sliding || victim.sliding
                || (absorber.radius > absorber.pinRadius * (1f - 0.35f * absorber.localWetness)
                && absorber.age > absorber.pinAge);
        absorber.merging = false;
        victim.merging = false;
        victim.alive = false;
        victim.radius = 0f;
        finished = true;
    }
}

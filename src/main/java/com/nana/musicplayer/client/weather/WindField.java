package com.nana.musicplayer.client.weather;

import java.util.Random;

/**
 * 随机风场。内部保存的是“风加速度”，强度由天气通道中的 wind 权重控制。
 * 阵风定时随机产生方向和大小，实际作用于粒子的横向漂移。
 */
public final class WindField {
    private final Random random = new Random();
    private float x;
    private float y;
    private float targetX;
    private float targetY;
    private float gustTimer = 1.2f;
    private float intensity;

    public void update(float dt, float targetIntensity) {
        float wanted = clamp01(targetIntensity);
        intensity += (wanted - intensity) * (1f - (float) Math.exp(-Math.max(0f, dt) * 2.2f));

        gustTimer -= dt;
        if (gustTimer <= 0f) {
            gustTimer = 2.0f + random.nextFloat() * 5.0f;
            boolean right = random.nextBoolean();
            float strength = 14f + random.nextFloat() * 46f;
            targetX = (right ? 1f : -1f) * strength;
            // 只给一点纵向分量，避免把雨雪整片吹成横向。
            targetY = (random.nextFloat() - 0.5f) * strength * 0.18f;
        }

        float k = 1f - (float) Math.exp(-Math.max(0f, dt) * 0.85f);
        x += (targetX - x) * k;
        y += (targetY - y) * k;
    }

    /** 当前风加速度的 X 分量（单位按 UI 设计空间，约 px/s²）。 */
    public float accelerationX() {
        return x * intensity;
    }

    public float accelerationY() {
        return y * intensity;
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}

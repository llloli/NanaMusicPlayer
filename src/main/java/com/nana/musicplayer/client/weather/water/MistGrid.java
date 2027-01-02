package com.nana.musicplayer.client.weather.water;

/**
 * 雨天雾气擦除场。
 *
 * <p>与细水痕分开维护：水痕记录很窄的湿润带，这里记录更宽的已擦除路径。
 * 滑动水珠经过时把路径上的值抬高，光学通道据此降低该处背景的模糊 LOD；
 * 数值随时间指数衰减，于是擦除后的清晰路径会慢慢被雾气重新覆盖。</p>
 */
final class MistGrid {
    static final int SIZE = 256;
    private static final float DECAY_SECONDS = 12f;
    private final float[] values = new float[SIZE * SIZE];

    void clear() {
        java.util.Arrays.fill(values, 0f);
    }

    void decay(float dt) {
        float factor = (float) Math.exp(-dt / DECAY_SECONDS);
        for (int i = 0; i < values.length; i++) {
            values[i] *= factor;
        }
    }

    /**
     * 在水滴路径上进行比水痕更宽的擦除。落点覆盖水滴主体宽度，避免只有一条
     * 细线清晰、周围仍然模糊。
     */
    void depositSegment(float x0, float y0, float x1, float y1,
                        float radius, float amount, float aspect) {
        float pad = Math.max(0.0038f, Math.min(radius * 1.15f, 0.024f));
        float minX = Math.min(x0, x1) - pad;
        float maxX = Math.max(x0, x1) + pad;
        float minY = Math.min(y0, y1) - pad;
        float maxY = Math.max(y0, y1) + pad;

        int u0 = clampIndex((int) Math.floor(minX / aspect * SIZE));
        int u1 = clampIndex((int) Math.floor(maxX / aspect * SIZE));
        int v0 = clampIndex((int) Math.floor((1f - maxY) * SIZE));
        int v1 = clampIndex((int) Math.floor((1f - minY) * SIZE));

        float dx = x1 - x0;
        float dy = y1 - y0;
        float lengthSq = dx * dx + dy * dy;
        for (int iv = v0; iv <= v1; iv++) {
            float py = 1f - (iv + 0.5f) / SIZE;
            for (int iu = u0; iu <= u1; iu++) {
                float px = (iu + 0.5f) / SIZE * aspect;
                float t = 0f;
                if (lengthSq > 1e-10f) {
                    t = ((px - x0) * dx + (py - y0) * dy) / lengthSq;
                    t = Math.max(0f, Math.min(1f, t));
                }
                float cx = x0 + dx * t;
                float cy = y0 + dy * t;
                float ox = px - cx;
                float oy = py - cy;
                float distance = (float) Math.sqrt(ox * ox + oy * oy);
                if (distance >= pad) {
                    continue;
                }
                float weight = 1f - distance / pad;
                weight *= weight;
                int index = iv * SIZE + iu;
                values[index] = Math.min(1f, values[index] + amount * weight);
            }
        }
    }

    void copyTo(float[] destination) {
        System.arraycopy(values, 0, destination, 0, Math.min(values.length, destination.length));
    }

    private static int clampIndex(int index) {
        return Math.max(0, Math.min(SIZE - 1, index));
    }
}

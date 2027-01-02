package com.nana.musicplayer.client.weather.water;

/**
 * 玻璃水滴留下的局部湿润场。
 *
 * <p>坐标覆盖整个屏幕 UV：u 向右，v 向上（与 OpenGL 纹理一致）。水滴在屏幕空间向下
 * 运动时，转换到 UV 后 v 会递减。湿润度会随时间衰减，GPU 侧再按阈值把低值淡出，
 * 因此水痕会先变细、再变淡。</p>
 */
final class WetnessGrid {
    static final int SIZE = 256;
    private static final float DECAY_SECONDS = 15f;
    private final float[] values = new float[SIZE * SIZE];

    void clear() {
        java.util.Arrays.fill(values, 0f);
    }

    /** 每步衰减；用指数衰减保证不同帧率下观感一致。 */
    void decay(float dt) {
        float factor = (float) Math.exp(-dt / DECAY_SECONDS);
        for (int i = 0; i < values.length; i++) {
            values[i] *= factor;
        }
    }

    /**
     * 在一段运动轨迹上盖下一条湿润带。
     *
     * @param x0/x1 轨迹起止点，屏幕高度单位，x 向右、y 向下
     * @param radius 水滴半径（屏幕高度单位）
     * @param amount 本步沉积量
     * @param aspect 屏幕宽高比，用来把 P 坐标换算回 UV
     */
    void depositSegment(float x0, float y0, float x1, float y1,
                        float radius, float amount, float aspect) {
        // 湿润痕迹要窄：即使大水滴也只留一条细带，而不是整颗水珠宽度的水膜。
        float pad = Math.max(0.0032f, Math.min(radius * 0.70f, 0.0052f));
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

    float sample(float x, float y, float aspect) {
        int iu = clampIndex((int) Math.floor(x / aspect * SIZE));
        int iv = clampIndex((int) Math.floor((1f - y) * SIZE));
        return values[iv * SIZE + iu];
    }

    void copyTo(float[] destination) {
        System.arraycopy(values, 0, destination, 0, Math.min(values.length, destination.length));
    }

    private static int clampIndex(int index) {
        return Math.max(0, Math.min(SIZE - 1, index));
    }
}

package com.nana.musicplayer.client.weather;

/**
 * 天气粒子数据模型。雨雪、水花、水痕和落雷通过同一套粒子系统更新；
 * 云层已经改为独立的三维体积着色器，不再生成云粒子。
 *
 * <p>{@code size} 统一表示粒子半径；雨丝的渲染宽度也用它。降水粒子按重力、阻力、
 * 风场和容器碰撞更新。</p>
 */
public final class WeatherParticle {
    public WeatherParticleKind kind = WeatherParticleKind.RAIN;
    public String effectId = "";
    public float x;
    public float y;
    public float vx;
    public float vy;
    public float size = 1f;
    public float age;
    public float life = Float.POSITIVE_INFINITY;
    public float gravity;
    public float drag;
    public float windFactor;
    public float restitution;
    public float friction;
    public float alpha = 1f;
    public int color = 0xFFFFFFFF;
    public boolean collide = true;
    public float depth = 0.5f;
    public int seed;
}

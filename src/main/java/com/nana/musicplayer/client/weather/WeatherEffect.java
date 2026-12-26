package com.nana.musicplayer.client.weather;

import io.github.ssbaxys.lumina.render.Canvas;

/**
 * 一个可组合的天气效果模块。
 *
 * <p>效果模块只负责发射、控制自己的粒子或自定义绘制；粒子物理、风场、容器碰撞和沉积
 * 由 {@link WeatherEngine} 的公共部分处理。</p>
 */
public interface WeatherEffect {
    /** 效果的稳定 id，例如 cloud、rain、snow、waterfilm、lightning。 */
    String id();

    default void update(WeatherEngine engine, float dt) {
    }

    /**
     * 场景层最底部的背景内容，在压暗层之前绘制（目前用于体积云）。
     * 需要盖在压暗层之上的场景效果仍使用 {@link #renderScene}。
     */
    default void renderSceneUnderlay(Canvas canvas, WeatherEngine engine) {
    }

    default void renderScene(Canvas canvas, WeatherEngine engine) {
    }

    default void renderOverlay(Canvas canvas, WeatherEngine engine) {
    }

    /** 该效果是否允许在允许它的容器上留下沉积。 */
    default boolean supportsDeposit() {
        return false;
    }

    /** 该效果自己的沉积能否继续叠高；雨、水痕默认不可以，雪可以。 */
    default boolean selfStacking() {
        return false;
    }
}

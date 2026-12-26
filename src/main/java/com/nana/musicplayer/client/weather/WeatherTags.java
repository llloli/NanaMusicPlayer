package com.nana.musicplayer.client.weather;

/**
 * 主窗口里给容器设置的 CSS 类标签。
 *
 * <p>标签只是 class 名，不需要在 CSS 中写规则：Lumina 会保留 class，天气模块扫描到后
 * 把它们作为物理容器使用。天气舞台现在就是 `#window`，标签可以直接加在窗口内的元素上。</p>
 *
 * <ul>
 *   <li>{@link #CONTAINER}：必需，表示这个元素参与天气物理碰撞；</li>
 *   <li>{@link #TOP_ONLY}：可选，只让顶面参与碰撞和堆积；</li>
 *   <li>{@link #DEPOSIT}：可选，允许所有支持沉积的效果在此堆积；</li>
 *   <li>{@link #DEPOSIT_PREFIX}+效果 id：可选，只允许指定效果堆积，例如
 *       {@code weather-deposit-snow}。</li>
 * </ul>
 */
public final class WeatherTags {
    public static final String CONTAINER = "weather-container";
    public static final String TOP_ONLY = "weather-top";
    public static final String DEPOSIT = "weather-deposit";
    public static final String DEPOSIT_PREFIX = "weather-deposit-";

    private WeatherTags() {
    }
}

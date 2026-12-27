package com.nana.musicplayer.client.weather;

/** 仅本次游戏会话有效的天气预览覆盖值，供调试指令使用。 */
public final class WeatherDebug {
    private static volatile WeatherReading forced;
    private static volatile String label = "";

    private WeatherDebug() {
    }

    public static void force(String name, WeatherReading reading) {
        label = name == null ? "" : name;
        forced = reading;
    }

    public static void clear() {
        forced = null;
        label = "";
    }

    public static WeatherReading forced() {
        return forced;
    }

    public static String label() {
        return label;
    }

    /** 有调试覆盖值时优先使用它；昼夜不属于天气调试，仍沿用真实采样结果。 */
    public static WeatherReading choose(WeatherReading actual) {
        WeatherReading value = forced;
        if (value == null) {
            return actual;
        }
        return new WeatherReading(value.available(), value.raining(), value.thundering(),
                value.precipitation(), actual.night());
    }
}

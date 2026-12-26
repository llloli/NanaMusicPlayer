package com.nana.musicplayer.client.weather;

/**
 * 一次天气采样结果。
 *
 * <p>这里把“是否处于下雨天气状态”和“玩家所在群系实际降什么”分开保存，
 * 这样才能表达“下雨天气但玩家群系不降水”的阴天，以及“只打雷、不下雨”。</p>
 *
 * @param available   当前维度是否有天气系统；下界、末地为 false
 * @param raining     {@code ClientLevel#isRaining()}
 * @param thundering  {@code ClientLevel#isThundering()}
 * @param precipitation 玩家所在群系的降水类型；只有 {@code raining} 为 true 时才参与效果判定
 */
public record WeatherReading(boolean available, boolean raining, boolean thundering,
                             PrecipitationType precipitation) {
    public static final WeatherReading UNAVAILABLE =
            new WeatherReading(false, false, false, PrecipitationType.NONE);
    public static final WeatherReading CLEAR =
            new WeatherReading(true, false, false, PrecipitationType.NONE);

    public WeatherReading {
        if (precipitation == null) {
            precipitation = PrecipitationType.NONE;
        }
    }

    /** 是否处于原版“下雨/雷暴”的大天气状态。 */
    public boolean overcast() {
        return available && (raining || thundering);
    }

    public boolean localRain() {
        return available && raining && precipitation == PrecipitationType.RAIN;
    }

    public boolean localSnow() {
        return available && raining && precipitation == PrecipitationType.SNOW;
    }
}

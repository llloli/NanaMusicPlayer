package com.nana.musicplayer.client.weather;

/** 把一次天气采样拆成云、雨、雪、雷、风、水痕的目标强度。 */
public final class WeatherResolver {
    private WeatherResolver() {
    }

    public static WeatherTargets resolve(WeatherReading reading) {
        if (reading == null || !reading.available()) {
            return WeatherTargets.NONE;
        }

        boolean overcast = reading.raining() || reading.thundering();
        boolean rain = reading.raining()
                && reading.precipitation() == PrecipitationType.RAIN;
        boolean snow = reading.raining()
                && reading.precipitation() == PrecipitationType.SNOW;
        boolean lightning = reading.thundering();

        return new WeatherTargets(
                overcast ? 0f : 1f,
                overcast ? 1f : 0f,
                // 下雪保留背景亮度；下雨、阴天无降水和雷暴仍保留压暗层。
                overcast && !snow ? 1f : 0f,
                rain ? 1f : 0f,
                snow ? 1f : 0f,
                lightning ? 1f : 0f,
                rain ? 1f : (snow ? 0.7f : 0f),
                rain ? 1f : 0f,
                reading.night()
        );
    }
}

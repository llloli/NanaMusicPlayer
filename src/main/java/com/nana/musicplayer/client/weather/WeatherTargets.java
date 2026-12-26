package com.nana.musicplayer.client.weather;

/**
 * 各天气效果的最终目标强度，所有分量都在 0..1。
 *
 * <p>云层分成“晴天薄云”和“阴雨厚云”两条独立通道，方便交叉淡入淡出；
 * 雨、雪、落雷、风、水痕彼此独立，因此可以组合出“只打雷不下雨”“下雨同时打雷”等状态。</p>
 */
public record WeatherTargets(float clearCloud, float overcastCloud, float dim,
                             float rain, float snow, float lightning,
                             float wind, float waterFilm) {
    public static final WeatherTargets NONE =
            new WeatherTargets(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
}

package com.nana.musicplayer.client.weather;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * 客户端天气采样器。
 *
 * <p>只读当前客户端世界、世界时间和玩家所在生物群系，不访问服务端、不联网、不读系统时间。
 * “是否下雨”和“玩家位置实际是雨还是雪”是两件事：沙漠等不降水群系在全局下雨时
 * 仍然是下雨状态，但局部降水为 NONE，从而得到阴天。昼夜来自客户端世界的 dayTime，
 * 供夜晚压暗晴天云层，并让白天的太阳星芒、日晕和镜头光晕平滑淡入淡出。</p>
 */
public final class WeatherSensor {
    public WeatherReading read() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        LocalPlayer player = minecraft.player;
        if (level == null || player == null) {
            return WeatherReading.UNAVAILABLE;
        }
        // 下界、末地以及没有天空光照的自定义维度暂时都不产生天气特效。
        if (level.dimension() == Level.NETHER || level.dimension() == Level.END
                || !level.dimensionType().hasSkyLight()) {
            return WeatherReading.UNAVAILABLE;
        }

        boolean raining = level.isRaining();
        boolean thundering = level.isThundering();
        PrecipitationType precipitation = PrecipitationType.NONE;
        if (raining) {
            var pos = player.blockPosition();
            Biome biome = level.getBiome(pos).value();
            Biome.Precipitation local = biome.getPrecipitationAt(pos);
            precipitation = switch (local) {
                case RAIN -> PrecipitationType.RAIN;
                case SNOW -> PrecipitationType.SNOW;
                default -> PrecipitationType.NONE;
            };
        }
        return new WeatherReading(true, raining, thundering, precipitation, nightFactor(level));
    }

    /**
     * 按游戏时间计算夜晚程度。
     *
     * <p>Minecraft 的 dayTime 以 24000 为一整天：6000 为正午，12000 日落，18000 午夜，
     * 24000/0 日出。这里用太阳高度角判断，太阳落到地平线以下后逐渐过渡到夜晚；
     * 黄昏/黎明约 40 秒的过渡会让晴天云层渐渐变暗、白天镜头光晕渐渐淡出，而不是瞬间切换。</p>
     */
    private static float nightFactor(ClientLevel level) {
        long cycle = Math.floorMod(level.getDayTime(), 24000L);
        double sunAngle = (cycle - 6000L) * (Math.PI * 2.0 / 24000.0);
        float sunHeight = (float) Math.cos(sunAngle);
        float t = clamp01((0.12f - sunHeight) / 0.24f);
        return t * t * (3f - 2f * t);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}

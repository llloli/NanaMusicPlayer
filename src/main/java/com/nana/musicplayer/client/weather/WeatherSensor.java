package com.nana.musicplayer.client.weather;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * 客户端天气采样器。
 *
 * <p>只读当前客户端世界和玩家所在生物群系，不访问服务端、不联网。
 * “是否下雨”和“玩家位置实际是雨还是雪”是两件事：沙漠等不降水群系在全局下雨时
 * 仍然是下雨状态，但局部降水为 NONE，从而得到阴天。</p>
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
        return new WeatherReading(true, raining, thundering, precipitation);
    }
}

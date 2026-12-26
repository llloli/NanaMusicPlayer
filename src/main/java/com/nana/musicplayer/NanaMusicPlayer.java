package com.nana.musicplayer;

import com.mojang.logging.LogUtils;
import com.nana.musicplayer.config.MusicPlayerConfig;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import org.slf4j.Logger;

/**
 * Nana Music Player 的 NeoForge 1.21.1 入口点。
 */
@Mod(NanaMusicPlayer.MODID)
public class NanaMusicPlayer {
    public static final String MODID = "nanamusicplayer";
    public static final Logger LOGGER = LogUtils.getLogger();

    public NanaMusicPlayer(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.CLIENT, MusicPlayerConfig.SPEC);
        LOGGER.info("[{}] mod constructed", MODID);
    }
}

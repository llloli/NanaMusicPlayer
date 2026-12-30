package com.nana.musicplayer.client.font.caxton;

import com.google.gson.JsonObject;
import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.client.font.FontBackend;
import com.nana.musicplayer.client.font.LoadedFont;
import net.minecraft.resources.ResourceLocation;
import xyz.flirora.caxton.dll.CaxtonInternal;
import xyz.flirora.caxton.font.CaxtonFont;
import xyz.flirora.caxton.font.CaxtonTypeface;
import xyz.flirora.caxton.font.ConfiguredCaxtonFont;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Caxton 后端的字体加载实现。
 *
 * <p>手动选择的字体固定使用 msdf 与 shrinkage=16；图集生成由 Caxton 在
 * {@link CaxtonFont} 构造过程中完成，并在成功后写入游戏目录的 caxton_cache。</p>
 */
public final class CaxtonBackend implements FontBackend {

    private static final String FONT_TECH = "msdf";
    private static final int FONT_SHRINKAGE = 16;
    private static final float DEFAULT_SHADOW_OFFSET = 0.5f;

    @Override
    public LoadedFont load(Path fontFile, String displayName) throws Exception {
        byte[] data = Files.readAllBytes(fontFile);
        JsonObject options = new JsonObject();
        options.addProperty("tech", FONT_TECH);
        options.addProperty("shrinkage", FONT_SHRINKAGE);

        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(
                NanaMusicPlayer.MODID,
                "config_font/" + Integer.toUnsignedString(displayName.hashCode(), 16));

        CaxtonFont font;
        try (InputStream input = new ByteArrayInputStream(data)) {
            font = new CaxtonFont(input, id, options);
        }

        long pointer = 0L;
        try {
            pointer = CaxtonInternal.configureFont(font.getFontPtr(), null);
            int ascender = font.getMetrics(CaxtonFont.Metrics.ASCENDER);
            float scale = ascender > 0 ? (float) (7.0d / ascender) : 1.0f;
            ConfiguredCaxtonFont configured = new ConfiguredCaxtonFont(
                    font, pointer, DEFAULT_SHADOW_OFFSET, scale,
                    false, 0.0f, 0.0f, 0.0f);
            CaxtonTypeface typeface = new CaxtonTypeface(configured, null, null, null);
            return new CaxtonLoadedFont(displayName, configured, typeface);
        } catch (Throwable error) {
            if (pointer != 0L) {
                CaxtonInternal.destroyConfiguredFont(pointer);
            }
            font.close();
            throw error;
        }
    }
}

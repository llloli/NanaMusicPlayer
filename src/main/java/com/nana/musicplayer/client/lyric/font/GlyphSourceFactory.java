package com.nana.musicplayer.client.lyric.font;

import com.nana.musicplayer.NanaMusicPlayer;
import net.neoforged.fml.ModList;

/**
 * 通过反射加载可选的 Caxton 字形来源，避免核心代码硬引用 Caxton。
 *
 * <p>{@code CaxtonGlyphSource} 直接 import Caxton 类，因此只在 Caxton 存在时才会解析。
 * 未安装 Caxton 或 Caxton 字形源初始化失败时，回退到 Minecraft 自身的字体图集；只有
 * 两种来源都不可用时，歌词渲染才会失败。</p>
 */
public final class GlyphSourceFactory {

    private static final String CAXTON_SOURCE =
            "com.nana.musicplayer.client.lyric.font.CaxtonGlyphSource";

    private GlyphSourceFactory() {
    }

    public static GlyphSource create() {
        if (ModList.get().isLoaded("caxton")) {
            try {
                Class<?> type = Class.forName(CAXTON_SOURCE);
                return (GlyphSource) type.getDeclaredConstructor().newInstance();
            } catch (Throwable error) {
                NanaMusicPlayer.LOGGER.warn("[lyric] Caxton glyph source unavailable: {}; "
                        + "falling back to vanilla fonts", error.toString());
            }
        } else {
            NanaMusicPlayer.LOGGER.info("[lyric] Caxton not loaded; using vanilla fallback");
        }
        try {
            return new VanillaGlyphSource();
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[lyric] vanilla glyph source unavailable: {}",
                    error.toString());
            return null;
        }
    }
}

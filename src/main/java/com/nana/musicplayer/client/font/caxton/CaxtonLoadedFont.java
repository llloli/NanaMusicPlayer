package com.nana.musicplayer.client.font.caxton;

import com.mojang.blaze3d.font.GlyphProvider;
import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.client.font.LoadedFont;
import com.nana.musicplayer.client.lyric.font.CaxtonGlyphSource;
import com.nana.musicplayer.client.lyric.font.GlyphSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.FontOption;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.resources.ResourceLocation;
import xyz.flirora.caxton.font.CaxtonFont;
import xyz.flirora.caxton.font.CaxtonTypeface;
import xyz.flirora.caxton.font.ConfiguredCaxtonFont;
import xyz.flirora.caxton.render.CaxtonGlyphCache;
import xyz.flirora.caxton.render.CaxtonTextRenderer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * 一个已加载的 Caxton 字体，按需构建界面 Font 与歌词字形来源。
 *
 * <p>界面 Font 通过自建 FontSet 实现：首项为手动选择的 Caxton 字体，
 * 后续保留当前 Minecraft 默认字体的可见 provider 作为缺字回退。这样既不需要
 * 修改全局 Minecraft 字体，也不会让资源包字体覆盖用户手动选择的字体。</p>
 */
final class CaxtonLoadedFont implements LoadedFont {

    private final String displayName;
    private final ConfiguredCaxtonFont configured;
    private final CaxtonTypeface typeface;
    private Font uiFont;
    private FontSet uiFontSet;
    private GlyphSource lyricSource;
    private boolean closed;

    CaxtonLoadedFont(String displayName, ConfiguredCaxtonFont configured,
                     CaxtonTypeface typeface) {
        this.displayName = displayName;
        this.configured = configured;
        this.typeface = typeface;
    }

    @Override
    public Font uiFont() {
        if (closed) {
            throw new IllegalStateException("字体资源已关闭");
        }
        if (uiFont == null) {
            uiFont = buildUiFont();
        }
        return uiFont;
    }

    @Override
    public GlyphSource lyricGlyphSource() {
        if (closed) {
            throw new IllegalStateException("字体资源已关闭");
        }
        if (lyricSource == null) {
            lyricSource = new CaxtonGlyphSource(configured, displayName);
        }
        return lyricSource;
    }

    private Font buildUiFont() {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            Font currentFont = minecraft.font;
            if (currentFont == null) {
                throw new IllegalStateException("Minecraft 字体尚未就绪");
            }
            Field fontsField = Font.class.getDeclaredField("fonts");
            fontsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Function<ResourceLocation, FontSet> baseFonts =
                    (Function<ResourceLocation, FontSet>) fontsField.get(currentFont);

            FontSet defaultSet = baseFonts.apply(Minecraft.DEFAULT_FONT);
            List<GlyphProvider.Conditional> providers = new ArrayList<>();
            providers.add(new GlyphProvider.Conditional(
                    typeface, FontOption.Filter.ALWAYS_PASS));
            if (defaultSet != null) {
                Field activeField = FontSet.class.getDeclaredField("activeProviders");
                activeField.setAccessible(true);
                Object active = activeField.get(defaultSet);
                if (active instanceof List<?> list) {
                    for (Object provider : list) {
                        if (provider instanceof GlyphProvider glyph) {
                            providers.add(new GlyphProvider.Conditional(
                                    glyph, FontOption.Filter.ALWAYS_PASS));
                        }
                    }
                }
            }

            String suffix = Integer.toUnsignedString(displayName.hashCode(), 16);
            FontSet customSet = new FontSet(
                    minecraft.getTextureManager(),
                    ResourceLocation.fromNamespaceAndPath(
                            NanaMusicPlayer.MODID, "runtime_font/" + suffix));
            customSet.reload(providers, Set.of());
            uiFontSet = customSet;

            Function<ResourceLocation, FontSet> fonts =
                    id -> id.equals(Minecraft.DEFAULT_FONT)
                            ? customSet
                            : baseFonts.apply(id);
            return new Font(fonts, false);
        } catch (Throwable error) {
            throw new IllegalStateException("无法创建界面字体: " + error, error);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (uiFontSet != null) {
            uiFontSet.close();
        }
        // Caxton 的全局字形缓存以字体为强引用键；释放时一并移除，避免旧字体常驻内存。
        try {
            CaxtonTextRenderer renderer = CaxtonTextRenderer.getInstance();
            if (renderer != null) {
                CaxtonGlyphCache cache = renderer.getCache();
                if (cache != null) {
                    cache.getLocations().remove(configured.font());
                }
            }
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[font] could not detach glyph cache for {}: {}",
                    displayName, error.toString());
        }
        typeface.close();
    }
}

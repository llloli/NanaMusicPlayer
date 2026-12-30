package com.nana.musicplayer.client.lyric.font;

import com.mojang.blaze3d.font.GlyphProvider;
import com.mojang.blaze3d.platform.NativeImage;
import com.nana.musicplayer.NanaMusicPlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import xyz.flirora.caxton.font.CaxtonFont;
import xyz.flirora.caxton.font.CaxtonFontOptions;
import xyz.flirora.caxton.font.CaxtonTypeface;
import xyz.flirora.caxton.font.ConfiguredCaxtonFont;
import xyz.flirora.caxton.layout.ShapingResult;
import xyz.flirora.caxton.render.CaxtonAtlas;
import xyz.flirora.caxton.render.CaxtonGlyphCache;
import xyz.flirora.caxton.render.CaxtonTextRenderer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 基于 Caxton 的 {@link GlyphSource}。
 *
 * <p>本类直接 import Caxton，因此只在 Caxton 存在时由 {@link GlyphSourceFactory}
 * 加载。它复用 Caxton 的字形图集、整形结果和度量，而不是自行栅格化字体。</p>
 */
public final class CaxtonGlyphSource implements GlyphSource {

    private final ConfiguredCaxtonFont configured;
    private final CaxtonFont font;
    private final CaxtonFontOptions options;
    private final CaxtonGlyphCache cache;
    private final CaxtonGlyphCache.Font cacheFont;
    private final String fontId;
    private final int unitsPerEm;
    private final Map<Integer, GlyphInfo> glyphs = new HashMap<>();

    /** 跟随游戏当前默认 Caxton 字体。 */
    public CaxtonGlyphSource() {
        this(requireConfiguredFont(), null);
    }

    /** 使用指定的 Caxton 字体，用于用户手动选择的字体。 */
    public CaxtonGlyphSource(ConfiguredCaxtonFont configured) {
        this(configured, null);
    }

    public CaxtonGlyphSource(ConfiguredCaxtonFont configured, String displayName) {
        if (configured == null) {
            throw new IllegalArgumentException("Caxton configured font is null");
        }
        CaxtonFont font = configured.font();

        // 使用 Caxton 的字形图集。手动字体固定由后端以 msdf/shrinkage=16 生成；
        // 歌词通过字体无关的字形路径绘制。
        this.configured = configured;
        this.font = font;
        this.options = font.getOptions();
        this.fontId = displayName == null || displayName.isBlank()
                ? font.getId().toString() : displayName;
        int units = font.getMetrics(CaxtonFont.Metrics.UNITS_PER_EM) & 0xFFFF;
        this.unitsPerEm = units > 0 ? units : 1000;
        this.cache = glyphCache();
        this.cacheFont = cache.forFont(font);
        NanaMusicPlayer.LOGGER.info(
                "[lyric] Caxton glyph source: font={} units={} tech={} range={}"
                        + " shrink={} margin={}",
                fontId, unitsPerEm, options.fontTech().getName(),
                options.range(), options.shrinkage(), options.margin());
    }

    private static ConfiguredCaxtonFont requireConfiguredFont() {
        try {
            ConfiguredCaxtonFont configured =
                    findConfiguredFont(Minecraft.getInstance());
            if (configured == null) {
                throw new IllegalStateException("Caxton default typeface is not loaded");
            }
            return configured;
        } catch (Throwable error) {
            throw new IllegalStateException(
                    "Could not initialise the Caxton glyph source", error);
        }
    }

    @Override
    public String fontId() {
        return fontId;
    }

    @Override
    public int unitsPerEm() {
        return unitsPerEm;
    }

    @Override
    public boolean supports(int codePoint) {
        return !font.isClosed() && font.supportsCodePoint(codePoint);
    }

    @Override
    public boolean isValid() {
        return !font.isClosed();
    }

    @Override
    public ShapedLine shape(String text) {
        if (font.isClosed()) {
            throw new IllegalStateException("Caxton font was closed (resource reload?)");
        }
        // Caxton 的第二个参数是 bidi run 列表，步长为 4：
        // [start, end, level, script]。当前歌词按单个 LTR run 处理即可。
        int[] bidiRuns = text.isEmpty() ? new int[0] : new int[]{0, text.length(), 0, 0};
        ShapingResult[] runs = configured.shape(text.toCharArray(), bidiRuns);
        List<ShapedGlyph> shaped = new ArrayList<>();
        int totalWidth = 0;
        for (ShapingResult run : runs) {
            for (int i = 0; i < run.numGlyphs(); i++) {
                int glyphId = run.glyphId(i);
                GlyphInfo info = glyphInfo(glyphId);
                if (info == null) {
                    continue;
                }
                shaped.add(new ShapedGlyph(info, run.advanceX(i), run.offsetX(i),
                        run.offsetY(i), run.clusterIndex(i)));
                totalWidth += run.advanceX(i);
            }
        }
        return new ShapedLine(shaped, totalWidth, unitsPerEm, fontId);
    }

    private GlyphInfo glyphInfo(int glyphId) {
        GlyphInfo cached = glyphs.get(glyphId);
        if (cached != null) {
            return cached;
        }
        try {
            long bbox = font.getBbox(glyphId);
            float bboxXMin = (short) bbox / (float) unitsPerEm;
            float bboxYMin = (short) (bbox >> 16) / (float) unitsPerEm;
            float bboxXMax = (short) (bbox >> 32) / (float) unitsPerEm;
            float bboxYMax = (short) (bbox >> 48) / (float) unitsPerEm;

            // 空格和其他零面积字形没有图集图像，只占用 advance。
            // 绘制代码会跳过 page 为 null 的字形，而不是每帧重试。
            long tlist = font.getTlistLocation(glyphId, 0);
            int rawWidth = (int) (tlist & 0xFFFF);
            int rawHeight = (int) ((tlist >>> 16) & 0xFFFF);
            if (rawWidth <= 0 || rawHeight <= 0) {
                GlyphInfo empty = new GlyphInfo(glyphId, null,
                        0f, 0f, 0f, 0f, 0f, 0f, 0f,
                        bboxXMin, bboxYMin, bboxXMax, bboxYMax,
                        options.range(), 0);
                glyphs.put(glyphId, empty);
                return empty;
            }

            long location = cacheFont.getOrCreateAtlasLocation(glyphId);
            if (location == 0L) {
                NanaMusicPlayer.LOGGER.warn("[lyric] no atlas location for glyph {}", glyphId);
                return null;
            }
            int x = CaxtonAtlas.getX(location);
            int y = CaxtonAtlas.getY(location);
            int width = CaxtonAtlas.getW(location);
            int height = CaxtonAtlas.getH(location);
            int page = CaxtonAtlas.getPage(location);
            ResourceLocation pageTexture = cache.getAtlasPage(page);
            float pageSize = CaxtonAtlas.PAGE_SIZE;
            if (pageTexture == null || pageSize <= 0f) {
                NanaMusicPlayer.LOGGER.warn("[lyric] invalid atlas page for glyph {}", glyphId);
                return null;
            }
            float shrinkage = (float) options.shrinkage();
            float widthEm = width * shrinkage / unitsPerEm;
            float heightEm = height * shrinkage / unitsPerEm;
            float marginEm = options.margin() * shrinkage / unitsPerEm;

            NativeImage.Format format = font.getPixelFormat();
            String tech = options.fontTech().getName();
            int rasterMode = 0;
            if ("raster".equalsIgnoreCase(tech)) {
                rasterMode = (format == NativeImage.Format.LUMINANCE
                        || format == NativeImage.Format.LUMINANCE_ALPHA) ? 2 : 1;
            }

            GlyphInfo info = new GlyphInfo(glyphId, pageTexture,
                    x / pageSize, y / pageSize,
                    (x + width) / pageSize, (y + height) / pageSize,
                    widthEm, heightEm, marginEm,
                    bboxXMin, bboxYMin, bboxXMax, bboxYMax,
                    options.range(), rasterMode);
            glyphs.put(glyphId, info);
            return info;
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[lyric] glyph {} failed: {}", glyphId, error.toString());
            return null;
        }
    }

    private static ConfiguredCaxtonFont findConfiguredFont(Minecraft minecraft)
            throws ReflectiveOperationException {
        Field fontsField = Font.class.getDeclaredField("fonts");
        fontsField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Function<ResourceLocation, FontSet> fonts =
                (Function<ResourceLocation, FontSet>) fontsField.get(minecraft.font);
        FontSet set = fonts.apply(Minecraft.DEFAULT_FONT);
        if (set == null) {
            return null;
        }
        CaxtonTypeface typeface = findTypeface(set, "activeProviders");
        if (typeface == null) {
            typeface = findTypeface(set, "allProviders");
        }
        return typeface == null ? null : typeface.getFontByStyle(Style.EMPTY);
    }

    private static CaxtonTypeface findTypeface(FontSet set, String fieldName)
            throws ReflectiveOperationException {
        Field field = FontSet.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object value = field.get(set);
        if (!(value instanceof List<?> list)) {
            return null;
        }
        for (Object entry : list) {
            Object provider = entry;
            if (entry instanceof GlyphProvider.Conditional conditional) {
                provider = conditional.provider();
            }
            if (provider instanceof CaxtonTypeface typeface) {
                return typeface;
            }
        }
        return null;
    }

    private static CaxtonGlyphCache glyphCache() {
        try {
            CaxtonTextRenderer renderer = CaxtonTextRenderer.getInstance();
            if (renderer != null && renderer.getCache() != null) {
                return renderer.getCache();
            }
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[lyric] CaxtonTextRenderer not ready: {}",
                    error.toString());
        }
        return new CaxtonGlyphCache(Minecraft.getInstance().getTextureManager());
    }
}

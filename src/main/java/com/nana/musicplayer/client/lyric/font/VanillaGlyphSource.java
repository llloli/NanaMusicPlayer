package com.nana.musicplayer.client.lyric.font;

import com.nana.musicplayer.NanaMusicPlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.FontTexture;
import net.minecraft.client.gui.font.GlyphRenderTypes;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.EmptyGlyph;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * 未安装 Caxton 时使用的 vanilla 字形来源。
 *
 * <p>直接读取 Minecraft 自己的字体图集：每个字符使用 {@link FontSet#getGlyph(int)}
 * 的烘焙字形和 UV，字体度量以 9px 行高为基准乘以 100 保存，避免整数精度损失。
 * 字形仍交给 {@code lyric_poc} 着色器绘制，因此逐字进度、水波、碎片和
 * 屏幕空间描边/发光路径无需另一套实现。</p>
 */
public final class VanillaGlyphSource implements GlyphSource {

    /** vanilla 字体以 9px 为一行基准，乘以 100 后作为字体单位。 */
    private static final int UNITS_PER_EM = 900;
    private static final float UNIT_SCALE = 100f;
    /** vanilla 字形顶部到基线的距离（9px 行高中的 7px）。 */
    private static final float BASELINE_PX = 7f;

    private static final Field FONT_FONTS = field(Font.class, "fonts");
    private static final Field FONT_FILTER_FISHY = field(Font.class, "filterFishyGlyphs");
    private static final Field FONT_SET_TEXTURES = field(FontSet.class, "textures");
    private static final Field FONT_TEXTURE_RENDER_TYPES =
            field(FontTexture.class, "renderTypes");
    private static final Field FONT_TEXTURE_COLORED = field(FontTexture.class, "colored");
    private static final Field GLYPH_RENDER_TYPES =
            field(BakedGlyph.class, "renderTypes");
    private static final Field GLYPH_U0 = field(BakedGlyph.class, "u0");
    private static final Field GLYPH_U1 = field(BakedGlyph.class, "u1");
    private static final Field GLYPH_V0 = field(BakedGlyph.class, "v0");
    private static final Field GLYPH_V1 = field(BakedGlyph.class, "v1");
    private static final Field GLYPH_LEFT = field(BakedGlyph.class, "left");
    private static final Field GLYPH_RIGHT = field(BakedGlyph.class, "right");
    private static final Field GLYPH_UP = field(BakedGlyph.class, "up");
    private static final Field GLYPH_DOWN = field(BakedGlyph.class, "down");
    private static final Field TEXTURE_STATE_TEXTURE =
            field(RenderType.CompositeState.class, "textureState");
    private static final Field TEXTURE_SHARD_TEXTURE =
            field(RenderStateShard.TextureStateShard.class, "texture");

    private final Font font;
    private final FontSet fontSet;
    private final Function<ResourceLocation, FontSet> fonts;
    private final boolean filterFishyGlyphs;
    private final Map<Integer, GlyphInfo> glyphs = new HashMap<>();
    private final Map<GlyphRenderTypes, PageInfo> pages = new HashMap<>();
    private final Set<ResourceLocation> configuredPages = new HashSet<>();
    private final FontTexture firstTexture;
    private final String fontId;
    private boolean warnedMissingPage;
    private boolean warnedPageMismatch;

    public VanillaGlyphSource() {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            this.font = minecraft.font;
            @SuppressWarnings("unchecked")
            Function<ResourceLocation, FontSet> fonts =
                    (Function<ResourceLocation, FontSet>) FONT_FONTS.get(font);
            this.fonts = fonts;
            this.filterFishyGlyphs = FONT_FILTER_FISHY.getBoolean(font);
            this.fontSet = fonts.apply(Minecraft.DEFAULT_FONT);
            if (this.fontSet == null) {
                throw new IllegalStateException("vanilla default font set is not loaded");
            }
            this.fontId = this.fontSet.name().toString();
            refreshPages();
            List<FontTexture> textures = currentTextures();
            this.firstTexture = textures.isEmpty() ? null : textures.get(0);
            NanaMusicPlayer.LOGGER.info(
                    "[lyric] vanilla glyph source: font={} textures={} units={}",
                    fontId, pages.size(), UNITS_PER_EM);
        } catch (Throwable error) {
            throw new IllegalStateException("Could not initialise the vanilla glyph source", error);
        }
    }

    @Override
    public String fontId() {
        return fontId;
    }

    @Override
    public int unitsPerEm() {
        return UNITS_PER_EM;
    }

    @Override
    public float glyphSizeRatio() {
        return 1.0f;
    }

    @Override
    public boolean supports(int codePoint) {
        return !(fontSet.getGlyph(codePoint) instanceof EmptyGlyph);
    }

    @Override
    public boolean isValid() {
        try {
            if (Minecraft.getInstance().font != font
                    || fonts.apply(Minecraft.DEFAULT_FONT) != fontSet) {
                return false;
            }
            // 切换字体选项时 FontSet 会原地重载并重建图集，首张图集页会被替换。
            List<FontTexture> textures = currentTextures();
            return firstTexture == null
                    || (!textures.isEmpty() && textures.get(0) == firstTexture);
        } catch (Throwable error) {
            return false;
        }
    }

    @Override
    public ShapedLine shape(String text) {
        if (!isValid()) {
            throw new IllegalStateException("vanilla font was reloaded");
        }
        List<ShapedGlyph> shaped = new ArrayList<>();
        int totalWidth = 0;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            var glyphInfo = fontSet.getGlyphInfo(codePoint, filterFishyGlyphs);
            BakedGlyph baked = fontSet.getGlyph(codePoint);
            GlyphInfo info = glyphInfo(codePoint, baked);
            int advance = Math.round(glyphInfo.getAdvance(false) * UNIT_SCALE);
            shaped.add(new ShapedGlyph(info, advance, 0, 0, i));
            totalWidth += advance;
            i += Character.charCount(codePoint);
        }
        return new ShapedLine(shaped, totalWidth, UNITS_PER_EM, fontId);
    }

    /** 取一个字符的烘焙字形数据；图集页是懒加载的，缺失时重新收集页表。 */
    private GlyphInfo glyphInfo(int codePoint, BakedGlyph baked) {
        GlyphInfo cached = glyphs.get(codePoint);
        if (cached != null) {
            return cached;
        }
        try {
            if (baked instanceof EmptyGlyph) {
                GlyphInfo empty = new GlyphInfo(codePoint, null,
                        0f, 0f, 0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 0f, 1f, 0);
                glyphs.put(codePoint, empty);
                return empty;
            }
            GlyphRenderTypes renderTypes =
                    (GlyphRenderTypes) GLYPH_RENDER_TYPES.get(baked);
            PageInfo page = pages.get(renderTypes);
            if (page == null) {
                // FontTexture 会随着新字形烘焙不断追加，页表必须按需刷新。
                refreshPages();
                page = pages.get(renderTypes);
            }
            // 页码映射可能因懒加载/重载出现偏差，优先直接从该字形的 RenderType
            // 读取真实图集资源；页表只保留彩色/强度模式和兜底。
            ResourceLocation pageTexture = renderTypeTexture(renderTypes);
            if (pageTexture == null && page != null) {
                pageTexture = page.texture();
            }
            if (page != null && pageTexture != null
                    && !page.texture().equals(pageTexture) && !warnedPageMismatch) {
                warnedPageMismatch = true;
                NanaMusicPlayer.LOGGER.info(
                        "[lyric] vanilla atlas page mismatch: mapped={} actual={}",
                        page.texture(), pageTexture);
            }
            if (pageTexture == null && !warnedMissingPage) {
                warnedMissingPage = true;
                NanaMusicPlayer.LOGGER.warn(
                        "[lyric] no atlas page for vanilla glyph {}", codePoint);
            }
            configurePage(pageTexture);
            float u0 = GLYPH_U0.getFloat(baked);
            float u1 = GLYPH_U1.getFloat(baked);
            float v0 = GLYPH_V0.getFloat(baked);
            float v1 = GLYPH_V1.getFloat(baked);
            float left = GLYPH_LEFT.getFloat(baked);
            float right = GLYPH_RIGHT.getFloat(baked);
            float up = GLYPH_UP.getFloat(baked);
            float down = GLYPH_DOWN.getFloat(baked);
            GlyphInfo info = new GlyphInfo(codePoint,
                    pageTexture,
                    u0, v0, u1, v1,
                    (right - left) / 9f, (down - up) / 9f, 0f,
                    left / 9f, (BASELINE_PX - down) / 9f,
                    right / 9f, (BASELINE_PX - up) / 9f,
                    1f, page == null ? 2 : page.rasterMode());
            glyphs.put(codePoint, info);
            return info;
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[lyric] vanilla glyph {} failed: {}",
                    codePoint, error.toString());
            GlyphInfo empty = new GlyphInfo(codePoint, null,
                    0f, 0f, 0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 1f, 0);
            glyphs.put(codePoint, empty);
            return empty;
        }
    }

    /**
     * 自定义着色器绕过了原版 RenderType 的纹理状态 setup，而 FontTexture 构造时不会主动
     * 设置 min/mag 过滤。新图集页若保持 OpenGL 默认的 mipmap 过滤，首次使用时会是不完整
     * 纹理，导致第一屏歌词出现块状/缺笔；这里按原版文字渲染的设置固定为最近邻。
     */
    private void configurePage(ResourceLocation page) {
        if (page == null || !configuredPages.add(page)) {
            return;
        }
        Minecraft.getInstance().getTextureManager().getTexture(page).setFilter(false, false);
    }

    /** 直接从字形 RenderType 的纹理状态读取图集资源，避免依赖页表下标。 */
    private static ResourceLocation renderTypeTexture(GlyphRenderTypes renderTypes) {
        if (renderTypes == null) {
            return null;
        }
        try {
            RenderType normal = renderTypes.normal();
            // CompositeRenderType 是包私有类，按运行时类型获取 state 字段。
            Field stateField = normal.getClass().getDeclaredField("state");
            stateField.setAccessible(true);
            Object state = stateField.get(normal);
            Object textureState = TEXTURE_STATE_TEXTURE.get(state);
            @SuppressWarnings("unchecked")
            Optional<ResourceLocation> texture =
                    (Optional<ResourceLocation>) TEXTURE_SHARD_TEXTURE.get(textureState);
            return texture.orElse(null);
        } catch (Throwable error) {
            return null;
        }
    }

    private List<FontTexture> currentTextures() throws IllegalAccessException {
        @SuppressWarnings("unchecked")
        List<FontTexture> textures = (List<FontTexture>) FONT_SET_TEXTURES.get(fontSet);
        return textures;
    }

    private void refreshPages() throws IllegalAccessException {
        List<FontTexture> textures = currentTextures();
        for (int i = 0; i < textures.size(); i++) {
            FontTexture texture = textures.get(i);
            GlyphRenderTypes renderTypes =
                    (GlyphRenderTypes) FONT_TEXTURE_RENDER_TYPES.get(texture);
            if (renderTypes == null || pages.containsKey(renderTypes)) {
                continue;
            }
            ResourceLocation page = fontSet.name().withSuffix("/" + i);
            boolean colored = FONT_TEXTURE_COLORED.getBoolean(texture);
            // 3 表示带颜色的 RGBA 字体图集；2 表示单通道强度图集。
            pages.put(renderTypes, new PageInfo(page, colored ? 3 : 2));
        }
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(
                    "Missing font field " + owner.getSimpleName() + "#" + name, error);
        }
    }

    private record PageInfo(ResourceLocation texture, int rasterMode) {
    }
}

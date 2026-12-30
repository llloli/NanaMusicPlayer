package com.nana.musicplayer.client.lyric;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.client.lyric.font.GlyphInfo;
import com.nana.musicplayer.client.lyric.font.GlyphSource;
import com.nana.musicplayer.client.lyric.font.GlyphSourceFactory;
import com.nana.musicplayer.client.lyric.font.ShapedLine;
import com.nana.musicplayer.client.lyric.layout.LyricLineLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 通过字体无关的 {@link GlyphSource} 路径绘制歌词行。
 *
 * <p>字形着色器负责填充、渐变和内发光。外发光与实心描边是
 * {@link LyricGlowRenderer} 中的屏幕空间通道；描边只做一次遮罩膨胀和合成，
 * 而不是反复盖章字形。</p>
 */
public final class LyricLineRenderer {

    /** 逐字符透视投影使用的相机距离。 */
    private static final float CAMERA_DISTANCE = 600f;

    private static GlyphSource source;
    private static ShaderInstance shader;
    private static boolean failed;

    private LyricLineRenderer() {
    }

    /** 切换歌词使用的字形来源；下一次绘制直接使用新来源。 */
    public static void setGlyphSource(GlyphSource newSource) {
        source = newSource;
        failed = false;
    }

    /** 清除手动字体，恢复跟随游戏资源包的默认字形来源。 */
    public static void resetGlyphSource() {
        source = null;
        failed = false;
    }

    public static boolean available() {
        if (source != null && !source.isValid()) {
            NanaMusicPlayer.LOGGER.info("[lyric] glyph source invalidated; rebuilding");
            source = null;
        }
        if (source != null && shader != null) {
            return true;
        }
        if (failed) {
            return false;
        }
        try {
            if (source == null) {
                source = GlyphSourceFactory.create();
            }
            if (source == null) {
                failed = true;
                return false;
            }
            if (shader == null) {
                shader = new ShaderInstance(Minecraft.getInstance().getResourceManager(),
                        ResourceLocation.fromNamespaceAndPath(
                                NanaMusicPlayer.MODID, "lyric_poc"),
                        DefaultVertexFormat.POSITION_TEX_COLOR);
            }
            NanaMusicPlayer.LOGGER.info("[lyric] HUD glyph source: font={} units={}",
                    source.fontId(), source.unitsPerEm());
            return true;
        } catch (Throwable error) {
            failed = true;
            NanaMusicPlayer.LOGGER.warn("[lyric] HUD glyph renderer unavailable: {}",
                    error.toString());
            return false;
        }
    }

    /** 使用与渲染相同的布局，以屏幕像素测量最宽的行。 */
    public static float measureSegments(List<String> segments, float lineHeightPx,
                                        float letterSpacingPx) {
        if (!available() || lineHeightPx <= 0f || segments.isEmpty()) {
            return 0f;
        }
        float sizePx = lineHeightPx * source.glyphSizeRatio();
        float widest = 0f;
        try {
            for (String segment : segments) {
                if (segment == null || segment.isEmpty()) {
                    continue;
                }
                ShapedLine shaped = source.shape(segment);
                if (shaped.glyphs().isEmpty()) {
                    continue;
                }
                widest = Math.max(widest,
                        LyricLineLayout.layout(shaped, sizePx, letterSpacingPx).totalWidthPx());
            }
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[lyric] measure failed: {}", error.toString());
            return 0f;
        }
        return widest;
    }

    /** 以屏幕像素测量一行。 */
    public static float measureText(String text, float lineHeightPx, float letterSpacingPx) {
        if (text == null || text.isEmpty()) {
            return 0f;
        }
        return measureSegments(List.of(text), lineHeightPx, letterSpacingPx);
    }

    /**
     * 返回一行里第 {@code sungChars} 个字符的像素 x（相对行首，含字符内的小数进度）。
     * 渐变边界用它定位，而不是按字符数线性插值，这样中英文混排（空格较窄）时边界不会漂移。
     */
    public static float boundaryX(String text, float sungChars, float lineHeightPx,
                                  float letterSpacingPx) {
        if (!available() || text == null || text.isEmpty() || sungChars <= 0f) {
            return 0f;
        }
        float sizePx = lineHeightPx * source.glyphSizeRatio();
        try {
            ShapedLine shaped = source.shape(text);
            if (shaped.glyphs().isEmpty()) {
                return 0f;
            }
            LyricLineLayout.Layout layout = LyricLineLayout.layout(shaped, sizePx, letterSpacingPx);
            int target = (int) Math.floor(sungChars);
            float frac = sungChars - target;
            float pen = 0f;
            for (LyricLineLayout.PlacedGlyph placed : layout.glyphs()) {
                int cluster = placed.shaped().clusterIndex();
                if (cluster >= target) {
                    return pen + placed.advancePx() * (cluster == target ? frac : 0f);
                }
                pen += placed.advancePx() + letterSpacingPx;
            }
            return pen;
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[lyric] boundary measure failed: {}",
                    error.toString());
            return 0f;
        }
    }

    /**
     * 绘制一组折行后的歌词行。
     *
     * @param segments       折行后的文本行
     * @param leftX          每一行起始处的屏幕 x（左对齐文本）
     * @param topY           当前块第一个文本行的屏幕 y
     * @param lineHeightPx   行的屏幕像素高度
     * @param letterSpacingPx 字形之间的额外间距，已按比例缩放
     * @param fullChars      已完整唱出的字符数（全局索引）
     * @param sungColor      已唱字形的 ARGB
     * @param unsungColor    未唱字形的 ARGB
     */
    public static void drawSegments(GuiGraphics graphics, List<String> segments,
                                    float leftX, float topY, float lineHeightPx,
                                    float letterSpacingPx, LyricEffects effects,
                                    int fullChars, int sungColor, int unsungColor) {
        drawSegments(graphics, segments, leftX, topY, lineHeightPx, letterSpacingPx,
                effects, fullChars, sungColor, unsungColor, null, 0);
    }

    /**
     * 动画变体。{@code charYOffsets} 按行内全局字符索引取值
     * （行内局部段索引 + {@code charBase}）。
     */
    public static void drawSegments(GuiGraphics graphics, List<String> segments,
                                    float leftX, float topY, float lineHeightPx,
                                    float letterSpacingPx, LyricEffects effects,
                                    int fullChars, int sungColor, int unsungColor,
                                    float[] charYOffsets, int charBase) {
        drawSegments(graphics, segments, leftX, topY, lineHeightPx, letterSpacingPx,
                effects, fullChars, sungColor, unsungColor, charYOffsets, charBase,
                0f, 0f, 0f);
    }

    /**
     * 3D 变体：每个字形按三个欧拉角（角度制）绕自身中心旋转，
     * 然后进行透视投影。
     */
    public static void drawSegments(GuiGraphics graphics, List<String> segments,
                                    float leftX, float topY, float lineHeightPx,
                                    float letterSpacingPx, LyricEffects effects,
                                    int fullChars, int sungColor, int unsungColor,
                                    float[] charYOffsets, int charBase,
                                    float rotXDeg, float rotYDeg, float rotZDeg) {
        LyricGlyphMotion motion = null;
        if (charYOffsets != null) {
            motion = new LyricGlyphMotion(charYOffsets.length);
            System.arraycopy(charYOffsets, 0, motion.offsetY, 0, charYOffsets.length);
        }
        drawSegmentsMotion(graphics, segments, leftX, topY, lineHeightPx,
                letterSpacingPx, effects, fullChars, sungColor, unsungColor,
                motion, charBase, rotXDeg, rotYDeg, rotZDeg);
    }

    /** 完整的逐字符 3D 变换变体（位置、旋转、缩放、深度）。 */
    public static void drawSegmentsMotion(GuiGraphics graphics, List<String> segments,
                                          float leftX, float topY, float lineHeightPx,
                                          float letterSpacingPx, LyricEffects effects,
                                          int fullChars, int sungColor, int unsungColor,
                                          LyricGlyphMotion motion, int charBase,
                                          float rotXDeg, float rotYDeg, float rotZDeg) {
        drawSegmentsMotionInternal(graphics, segments, leftX, topY, lineHeightPx,
                letterSpacingPx, effects, fullChars, sungColor, unsungColor, motion,
                charBase, rotXDeg, rotYDeg, rotZDeg);
    }

    private static void drawSegmentsMotionInternal(GuiGraphics graphics, List<String> segments,
                                                   float leftX, float topY, float lineHeightPx,
                                                   float letterSpacingPx, LyricEffects effects,
                                                   int fullChars, int sungColor, int unsungColor,
                                                   LyricGlyphMotion motion, int charBase,
                                                   float rotXDeg, float rotYDeg, float rotZDeg) {
        if (segments.isEmpty() || lineHeightPx <= 0f) {
            return;
        }
        int guiWidth = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int guiHeight = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        float cameraX = motion != null && !Float.isNaN(motion.cameraX)
                ? motion.cameraX : guiWidth * 0.5f;
        float cameraY = motion != null && !Float.isNaN(motion.cameraY)
                ? motion.cameraY : guiHeight * 0.5f;
        ShaderInstance previousShader = RenderSystem.getShader();
        boolean cullWasEnabled = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        if (cullWasEnabled) {
            RenderSystem.disableCull();
        }
        try {
            float sizePx = lineHeightPx * source.glyphSizeRatio();
            Matrix4f matrix = graphics.pose().last().pose();
            int segmentStart = 0;

            for (int row = 0; row < segments.size(); row++) {
                String segment = segments.get(row);
                if (segment.isEmpty()) {
                    continue;
                }
                ShapedLine shaped = source.shape(segment);
                if (shaped.glyphs().isEmpty()) {
                    continue;
                }
                LyricLineLayout.Layout layout =
                        LyricLineLayout.layout(shaped, sizePx, letterSpacingPx);
                float rowTop = topY + row * lineHeightPx;
                // 以 Minecraft 在 9 px 行框中 7 px 处的基线按比例换算。
                // 按 bbox 顶部对齐（而不是逐个字形居中）可让拉丁字母的升部/降部
                // 保持在同一基线上。
                float baselineY = rowTop + lineHeightPx * (7.0f / 9.0f);
                float rowLeft = leftX;

                Map<ResourceLocation, List<LyricLineLayout.PlacedGlyph>> pages =
                        new LinkedHashMap<>();
                for (LyricLineLayout.PlacedGlyph placed : layout.glyphs()) {
                    GlyphInfo info = placed.shaped().info();
                    if (info.page() == null || info.widthEm() <= 0f || info.heightEm() <= 0f) {
                        continue;
                    }
                    int globalIndex = segmentStart + placed.shaped().clusterIndex();
                    // fullChars 是已完整唱出的字符数；当前正在唱的字符仍使用
                    // unsungColor（启用渐变时由渐变边界处理它的部分填充）。
                    int color = globalIndex < fullChars ? sungColor : unsungColor;
                    if (((color >>> 24) & 0xFF) == 0) {
                        continue;
                    }
                    pages.computeIfAbsent(placed.shaped().info().page(),
                            ignored -> new ArrayList<>()).add(placed);
                }

                for (Map.Entry<ResourceLocation, List<LyricLineLayout.PlacedGlyph>> entry
                        : pages.entrySet()) {
                    begin(entry.getKey(), entry.getValue().get(0).shaped().info(), effects);
                    var buffer = Tesselator.getInstance()
                            .begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                    for (LyricLineLayout.PlacedGlyph placed : entry.getValue()) {
                        GlyphInfo info = placed.shaped().info();
                        int globalIndex = segmentStart + placed.shaped().clusterIndex();
                        int color = globalIndex < fullChars ? sungColor : unsungColor;
                        float glyphWidth = placed.widthPx();
                        float glyphHeight = info.heightEm() * sizePx;
                        float x = rowLeft + placed.leftX();
                        float y = baselineY - (info.bboxYMaxEm() + info.marginEm()) * sizePx;
                        int charIndex = charBase + globalIndex;
                        float offsetX = 0f;
                        float offsetY = 0f;
                        float offsetZ = 0f;
                        float motionRotX = 0f;
                        float motionRotY = 0f;
                        float motionRotZ = 0f;
                        float scale = 1f;
                        float stretchY = 0f;
                        if (motion != null && charIndex >= 0
                                && charIndex < motion.length()) {
                            offsetX = motion.offsetX[charIndex];
                            offsetY = motion.offsetY[charIndex];
                            offsetZ = motion.offsetZ[charIndex];
                            motionRotX = motion.rotX[charIndex];
                            motionRotY = motion.rotY[charIndex];
                            motionRotZ = motion.rotZ[charIndex];
                            scale = motion.scale[charIndex];
                            stretchY = motion.stretchY[charIndex];
                        }
                        float charAlpha = motion != null && charIndex >= 0
                                && charIndex < motion.length()
                                ? motion.charAlpha[charIndex] : 1f;
                        float lineAlpha = motion == null ? 1f
                                : motion.alpha * charAlpha;
                        addQuad(buffer, matrix, info, x + offsetX, y + offsetY,
                                glyphWidth, glyphHeight, color,
                                rotXDeg + motionRotX, rotYDeg + motionRotY,
                                rotZDeg + motionRotZ, scale, offsetZ, stretchY,
                                cameraX, cameraY, lineAlpha);
                    }
                    BufferUploader.drawWithShader(buffer.buildOrThrow());
                    RenderSystem.disableBlend();
                }
                segmentStart += segment.length();
            }
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            if (previousShader != null) {
                RenderSystem.setShader(() -> previousShader);
            }
            if (cullWasEnabled) {
                RenderSystem.enableCull();
            }
        }
    }

    private static void begin(ResourceLocation page, GlyphInfo info,
                              LyricEffects effects) {
        RenderSystem.setShader(() -> shader);
        RenderSystem.setShaderTexture(0, page);
        shader.safeGetUniform("UnitRange").set(Math.max(1.0f, info.range()));
        shader.safeGetUniform("RasterMode").set((float) info.rasterMode());

        int color = effects.color();
        float red = ((color >> 16) & 0xFF) / 255.0f;
        float green = ((color >> 8) & 0xFF) / 255.0f;
        float blue = (color & 0xFF) / 255.0f;

        // 内发光是更亮的核心；外描边是 LyricGlowRenderer 中独立的遮罩膨胀通道，
        // 因此不会把字形四边形反复盖章。
        float glowMix = 0.55f;
        float glowRed = red + (1.0f - red) * glowMix;
        float glowGreen = green + (1.0f - green) * glowMix;
        float glowBlue = blue + (1.0f - blue) * glowMix;

        shader.safeGetUniform("GlowWidth").set(
                Math.max(0.001f, effects.innerGlowWidth()));
        shader.safeGetUniform("GlowStrength").set(
                Math.max(0f, Math.min(1f, effects.innerGlowOpacity())));
        shader.safeGetUniform("GlowColor").set(glowRed, glowGreen, glowBlue, 1.0f);

        shader.safeGetUniform("GradientEnabled").set(effects.gradient() ? 1.0f : 0.0f);
        int gradientStart = effects.gradientStart();
        int gradientMid = effects.gradientMid();
        int gradientEnd = effects.gradientEnd();
        shader.safeGetUniform("GradientStart").set(
                ((gradientStart >> 16) & 0xFF) / 255.0f,
                ((gradientStart >> 8) & 0xFF) / 255.0f,
                (gradientStart & 0xFF) / 255.0f);
        shader.safeGetUniform("GradientMid").set(
                ((gradientMid >> 16) & 0xFF) / 255.0f,
                ((gradientMid >> 8) & 0xFF) / 255.0f,
                (gradientMid & 0xFF) / 255.0f);
        shader.safeGetUniform("GradientEnd").set(
                ((gradientEnd >> 16) & 0xFF) / 255.0f,
                ((gradientEnd >> 8) & 0xFF) / 255.0f,
                (gradientEnd & 0xFF) / 255.0f);
        shader.safeGetUniform("GradientBoundary").set(effects.gradientBoundary());
        shader.safeGetUniform("GradientBand").set(Math.max(0.001f, effects.gradientBand()));
        shader.safeGetUniform("GradientBand2").set(
                Math.max(0.001f, effects.gradientBand2()));

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }

    private static void addQuad(VertexConsumer buffer, Matrix4f matrix, GlyphInfo info,
                                float x, float y, float width, float height, int color,
                                float rotXDeg, float rotYDeg, float rotZDeg,
                                float scale, float centerZ, float stretchY,
                                float cameraX, float cameraY, float lineAlpha) {
        float alpha = ((color >>> 24) & 0xFF) / 255.0f * lineAlpha;
        float red = ((color >> 16) & 0xFF) / 255.0f;
        float green = ((color >> 8) & 0xFF) / 255.0f;
        float blue = (color & 0xFF) / 255.0f;

        if (rotXDeg == 0f && rotYDeg == 0f && rotZDeg == 0f
                && scale == 1f && centerZ == 0f && Math.abs(stretchY) < 0.001f) {
            buffer.addVertex(matrix, x, y + height, 0.0f)
                    .setUv(info.u0(), info.v1()).setColor(red, green, blue, alpha);
            buffer.addVertex(matrix, x + width, y + height, 0.0f)
                    .setUv(info.u1(), info.v1()).setColor(red, green, blue, alpha);
            buffer.addVertex(matrix, x + width, y, 0.0f)
                    .setUv(info.u1(), info.v0()).setColor(red, green, blue, alpha);
            buffer.addVertex(matrix, x, y, 0.0f)
                    .setUv(info.u0(), info.v0()).setColor(red, green, blue, alpha);
            return;
        }

        Matrix4f rotation = new Matrix4f()
                .rotateX((float) Math.toRadians(rotXDeg))
                .rotateY((float) Math.toRadians(rotYDeg))
                .rotateZ((float) Math.toRadians(rotZDeg));
        float safeScale = Math.max(0.0001f, scale);
        float finalHeight = Math.max(1f, height * scale + stretchY * scale);
        float cx = x + width * 0.5f;
        // 保持字形底边固定：正值向上拉伸，负值从顶边向下压缩。
        float cy = Math.abs(stretchY) < 0.001f
                ? y + height * 0.5f
                : y + height - finalHeight * 0.5f;
        float halfHeight = finalHeight * 0.5f / safeScale;
        addQuadVertex(buffer, matrix, rotation, info.u0(), info.v1(),
                -width * 0.5f, halfHeight, cx, cy, centerZ, scale,
                cameraX, cameraY, red, green, blue, alpha);
        addQuadVertex(buffer, matrix, rotation, info.u1(), info.v1(),
                width * 0.5f, halfHeight, cx, cy, centerZ, scale,
                cameraX, cameraY, red, green, blue, alpha);
        addQuadVertex(buffer, matrix, rotation, info.u1(), info.v0(),
                width * 0.5f, -halfHeight, cx, cy, centerZ, scale,
                cameraX, cameraY, red, green, blue, alpha);
        addQuadVertex(buffer, matrix, rotation, info.u0(), info.v0(),
                -width * 0.5f, -halfHeight, cx, cy, centerZ, scale,
                cameraX, cameraY, red, green, blue, alpha);
    }

    private static void addQuadVertex(VertexConsumer buffer, Matrix4f matrix,
                                      Matrix4f rotation, float u, float v,
                                      float localX, float localY,
                                      float centerX, float centerY, float centerZ,
                                      float scale, float cameraX, float cameraY,
                                      float red, float green, float blue, float alpha) {
        Vector4f point = rotation.transform(
                new Vector4f(localX * scale, localY * scale, 0f, 1f));
        float worldX = centerX + point.x;
        float worldY = centerY + point.y;
        float worldZ = centerZ + point.z;
        float perspective = CAMERA_DISTANCE / Math.max(1f, CAMERA_DISTANCE - worldZ);
        buffer.addVertex(matrix, cameraX + (worldX - cameraX) * perspective,
                        cameraY + (worldY - cameraY) * perspective, 0f)
                .setUv(u, v).setColor(red, green, blue, alpha);
    }
}

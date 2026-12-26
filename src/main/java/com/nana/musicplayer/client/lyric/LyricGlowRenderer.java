package com.nana.musicplayer.client.lyric;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.nana.musicplayer.NanaMusicPlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * 当前歌词行的屏幕空间外发光与描边。
 *
 * <p>光晕在与清晰文本相同的 GUI 坐标处绘制到全屏目标，使用可分离高斯模糊，
 * 然后<em>全屏</em>合成。合成整个目标（而不是子矩形）可以让发光精确落在字形
 * 坐标上：不存在可能造成垂直漂移的矩形/UV 偏移。</p>
 *
 * <p>描边使用独立的全屏 alpha 遮罩（{@link #beginSource}），通过 {@code lyric_dilate}
 * 膨胀一次，再用单一纯色合成（{@link #endOutline}）。遮罩包含逐字形的运动/透明度，
 * 但描边颜色不会被重复混合；宽描边时膨胀着色器会增加角度采样以保持边缘平滑。</p>
 */
public final class LyricGlowRenderer {

    private static final float BLUR_SCALE = 0.25f;
    private static final int BLUR_ITERATIONS = 2;

    private static TextureTarget target;
    private static TextureTarget temp;
    private static TextureTarget outlineTarget;
    private static TextureTarget outlineTemp;
    private static int outlineDisplayWidth;
    private static int outlineDisplayHeight;
    private static ShaderInstance blurShader;
    private static boolean blurFailed;
    private static ShaderInstance dilateShader;
    private static boolean dilateFailed;
    private static boolean scissorWasEnabled;
    private static final int[] SCISSOR_BOX = new int[4];
    private static boolean depthWasEnabled;
    private static boolean depthMask;
    private static boolean cullWasEnabled;
    private static boolean stencilWasEnabled;
    private static final int[] COLOR_MASK = new int[4];

    private LyricGlowRenderer() {
    }

    public static void begin(int width, int height) {
        saveRenderState();
        ensureTarget(width, height);
        target.bindWrite(true);
        RenderSystem.clearColor(0f, 0f, 0f, 0f);
        RenderSystem.clear(com.mojang.blaze3d.platform.GlConst.GL_COLOR_BUFFER_BIT, false);
    }

    /**
     * 为非模糊的遮罩通道绑定并清空全屏层。
     *
     * <p>{@code width/height} 是 GUI 坐标，但目标至少按两倍分辨率分配（GUI 缩放更高时
     * 按原生帧缓冲分辨率）。GUI 投影保持不变，绘制到更大的视口时会自动缩放字形，
     * 因此清晰描边不是从 GUI 纹素放大而来。</p>
     */
    public static void beginSource(int width, int height) {
        saveRenderState();
        float scale = (float) Math.max(2.0,
                Minecraft.getInstance().getWindow().getGuiScale());
        outlineDisplayWidth = Math.max(1, width);
        outlineDisplayHeight = Math.max(1, height);
        int targetWidth = Math.max(1, Math.round(width * scale));
        int targetHeight = Math.max(1, Math.round(height * scale));
        ensureOutlineTarget(targetWidth, targetHeight);
        outlineTarget.bindWrite(true);
        RenderSystem.clearColor(0f, 0f, 0f, 0f);
        RenderSystem.clear(com.mojang.blaze3d.platform.GlConst.GL_COLOR_BUFFER_BIT, false);
    }

    /** 不进行模糊，直接把该层合成一次（当前描边路径使用 {@link #endOutline}）。 */
    public static void endSource(GuiGraphics graphics, int color, float opacity) {
        graphics.flush();
        Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
        composite(graphics, outlineTarget, color, opacity, 0f,
                outlineDisplayWidth, outlineDisplayHeight);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        restoreRenderState();
    }

    /**
     * 把 {@link #outlineTarget} 中的单张白色遮罩扩展 {@code radius} 像素，
     * 再把结果合成一次。这样既避免盖章重叠，也避免对图层进行多次写入。
     */
    public static void endOutline(GuiGraphics graphics, int color, float opacity,
                                  float radius) {
        graphics.flush();
        var minecraft = Minecraft.getInstance();
        if (!ensureDilateShader()) {
            minecraft.getMainRenderTarget().bindWrite(true);
            restoreRenderState();
            return;
        }
        int width = outlineTarget.width;
        int height = outlineTarget.height;
        float pixelScale = outlineDisplayWidth > 0
                ? (float) width / outlineDisplayWidth : 1f;

        outlineTemp.bindWrite(true);
        drawDilate(outlineTarget.getColorTextureId(), width, height,
                radius * pixelScale, outlineDisplayWidth, outlineDisplayHeight);

        minecraft.getMainRenderTarget().bindWrite(true);
        // 上移 0.8 个 GUI 像素，补偿描边相对填充的垂直对齐。
        composite(graphics, outlineTemp, color, opacity, -0.8f,
                outlineDisplayWidth, outlineDisplayHeight);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        restoreRenderState();
    }

    private static boolean ensureDilateShader() {
        if (dilateShader != null) {
            return true;
        }
        if (dilateFailed) {
            return false;
        }
        try {
            dilateShader = new ShaderInstance(Minecraft.getInstance().getResourceManager(),
                    ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "lyric_dilate"),
                    DefaultVertexFormat.POSITION_TEX);
            return true;
        } catch (Throwable error) {
            dilateFailed = true;
            NanaMusicPlayer.LOGGER.warn("[lyric] outline dilate shader failed: {}",
                    error.toString());
            return false;
        }
    }

    private static void drawDilate(int textureId, int width, int height, float radius,
                                   float quadWidth, float quadHeight) {
        RenderSystem.setShader(() -> dilateShader);
        RenderSystem.setShaderTexture(0, textureId);
        dilateShader.safeGetUniform("Radius").set(Math.max(0.01f, radius));
        dilateShader.safeGetUniform("TexelSize").set(1f / width, 1f / height);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();

        Matrix4f matrix = new Matrix4f();
        var buffer = Tesselator.getInstance()
                .begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        // GUI 投影保持不变，因此四边形继续使用 GUI 坐标；
        // 高分辨率视口会把它缩放到完整的描边目标。
        buffer.addVertex(matrix, 0f, quadHeight, 0f).setUv(0f, 0f);
        buffer.addVertex(matrix, quadWidth, quadHeight, 0f).setUv(1f, 0f);
        buffer.addVertex(matrix, quadWidth, 0f, 0f).setUv(1f, 1f);
        buffer.addVertex(matrix, 0f, 0f, 0f).setUv(0f, 1f);
        BufferUploader.drawWithShader(buffer.buildOrThrow());
    }

    /** 模糊目标，并在原始坐标处把它合成到整个 GUI 上。 */
    public static void end(GuiGraphics graphics, int color, int radius, float opacity) {
        graphics.flush();

        var minecraft = Minecraft.getInstance();
        if (!ensureBlurShader()) {
            minecraft.getMainRenderTarget().bindWrite(true);
            restoreRenderState();
            return;
        }

        int width = target.width;
        int height = target.height;
        float blurScale = Math.max(0.5f, radius * BLUR_SCALE);

        for (int i = 0; i < BLUR_ITERATIONS; i++) {
            temp.bindWrite(true);
            drawBlur(target.getColorTextureId(), 1f, 0f, blurScale, width, height);

            target.bindWrite(true);
            drawBlur(temp.getColorTextureId(), 0f, 1f, blurScale, width, height);
        }

        minecraft.getMainRenderTarget().bindWrite(true);
        composite(graphics, target, color, opacity);

        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        restoreRenderState();
    }

    private static void saveRenderState() {
        scissorWasEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        if (scissorWasEnabled) {
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, SCISSOR_BOX);
            RenderSystem.disableScissor();
        }
        depthWasEnabled = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        cullWasEnabled = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        stencilWasEnabled = GL11.glIsEnabled(GL11.GL_STENCIL_TEST);
        GL11.glGetIntegerv(GL11.GL_COLOR_WRITEMASK, COLOR_MASK);

        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        GL11.glDisable(GL11.GL_STENCIL_TEST);
        RenderSystem.colorMask(true, true, true, true);
    }

    private static void restoreRenderState() {
        RenderSystem.colorMask(COLOR_MASK[0] != 0, COLOR_MASK[1] != 0,
                COLOR_MASK[2] != 0, COLOR_MASK[3] != 0);
        RenderSystem.depthMask(depthMask);
        if (depthWasEnabled) {
            RenderSystem.enableDepthTest();
        } else {
            RenderSystem.disableDepthTest();
        }
        if (cullWasEnabled) {
            RenderSystem.enableCull();
        } else {
            RenderSystem.disableCull();
        }
        if (stencilWasEnabled) {
            GL11.glEnable(GL11.GL_STENCIL_TEST);
        } else {
            GL11.glDisable(GL11.GL_STENCIL_TEST);
        }
        if (scissorWasEnabled) {
            RenderSystem.enableScissor(SCISSOR_BOX[0], SCISSOR_BOX[1],
                    SCISSOR_BOX[2], SCISSOR_BOX[3]);
            scissorWasEnabled = false;
        }
    }

    private static boolean ensureBlurShader() {
        if (blurShader != null) {
            return true;
        }
        if (blurFailed) {
            return false;
        }
        try {
            blurShader = new ShaderInstance(Minecraft.getInstance().getResourceManager(),
                    ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "lyric_blur"),
                    DefaultVertexFormat.POSITION_TEX);
            return true;
        } catch (Throwable error) {
            blurFailed = true;
            NanaMusicPlayer.LOGGER.warn("[lyric] glow blur shader failed: {}", error.toString());
            return false;
        }
    }

    private static void drawBlur(int textureId, float dirX, float dirY, float scale,
                                 int width, int height) {
        RenderSystem.setShader(() -> blurShader);
        RenderSystem.setShaderTexture(0, textureId);
        blurShader.safeGetUniform("BlurDir").set(dirX, dirY);
        blurShader.safeGetUniform("BlurScale").set(scale);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();

        Matrix4f matrix = new Matrix4f();
        var buffer = Tesselator.getInstance()
                .begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        // 覆盖整个目标的四边形。垂直翻转被应用偶数次（每次迭代两遍），
        // 因此最终目标保持 GUI 方向。
        buffer.addVertex(matrix, 0f, height, 0f).setUv(0f, 1f);
        buffer.addVertex(matrix, width, height, 0f).setUv(1f, 1f);
        buffer.addVertex(matrix, width, 0f, 0f).setUv(1f, 0f);
        buffer.addVertex(matrix, 0f, 0f, 0f).setUv(0f, 0f);
        BufferUploader.drawWithShader(buffer.buildOrThrow());
    }

    private static void composite(GuiGraphics graphics, TextureTarget source,
                                  int color, float opacity) {
        // 在这条 GL 路径上，FBO 源比屏幕空间字形略高；
        // 将合成下移，让发光层保持以文字为中心。
        composite(graphics, source, color, opacity, 1f);
    }

    private static void composite(GuiGraphics graphics, TextureTarget source,
                                  int color, float opacity, float yOffset) {
        composite(graphics, source, color, opacity, yOffset,
                source.width, source.height);
    }

    private static void composite(GuiGraphics graphics, TextureTarget source,
                                  int color, float opacity, float yOffset,
                                  float displayWidth, float displayHeight) {
        float width = displayWidth;
        float height = displayHeight;
        float top = yOffset;
        float bottom = yOffset + height;

        float red = ((color >> 16) & 0xFF) / 255f;
        float green = ((color >> 8) & 0xFF) / 255f;
        float blue = (color & 0xFF) / 255f;
        float strength = Math.max(0f, Math.min(1f, opacity));

        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderTexture(0, source.getColorTextureId());
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.setShaderColor(red * strength, green * strength, blue * strength,
                strength);

        Matrix4f matrix = graphics.pose().last().pose();
        var buffer = Tesselator.getInstance()
                .begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        buffer.addVertex(matrix, 0f, bottom, 0f).setUv(0f, 0f);
        buffer.addVertex(matrix, width, bottom, 0f).setUv(1f, 0f);
        buffer.addVertex(matrix, width, top, 0f).setUv(1f, 1f);
        buffer.addVertex(matrix, 0f, top, 0f).setUv(0f, 1f);
        BufferUploader.drawWithShader(buffer.buildOrThrow());
    }

    private static void ensureTarget(int width, int height) {
        boolean recreated = false;
        if (target == null) {
            target = new TextureTarget(Math.max(1, width), Math.max(1, height), false, false);
            temp = new TextureTarget(Math.max(1, width), Math.max(1, height), false, false);
            recreated = true;
        } else if (target.width != width || target.height != height) {
            target.resize(Math.max(1, width), Math.max(1, height), false);
            temp.resize(Math.max(1, width), Math.max(1, height), false);
            recreated = true;
        }
        if (recreated) {
            useFloatFormat(target, Math.max(1, width), Math.max(1, height));
            useFloatFormat(temp, Math.max(1, width), Math.max(1, height));
            useLinearFilter(target);
            useLinearFilter(temp);
        }
    }

    private static void ensureOutlineTarget(int width, int height) {
        int w = Math.max(1, width);
        int h = Math.max(1, height);
        if (outlineTarget == null || outlineTemp == null) {
            outlineTarget = new TextureTarget(w, h, false, false);
            outlineTemp = new TextureTarget(w, h, false, false);
            useLinearFilter(outlineTarget);
            useLinearFilter(outlineTemp);
        } else if (outlineTarget.width != w || outlineTarget.height != h) {
            outlineTarget.resize(w, h, false);
            outlineTemp.resize(w, h, false);
            useLinearFilter(outlineTarget);
            useLinearFilter(outlineTemp);
        }
    }

    private static void useFloatFormat(TextureTarget textureTarget, int width, int height) {
        RenderSystem.bindTexture(textureTarget.getColorTextureId());
        GlStateManager._texImage2D(com.mojang.blaze3d.platform.GlConst.GL_TEXTURE_2D, 0,
                0x881A /* GL_RGBA16F */, width, height, 0,
                com.mojang.blaze3d.platform.GlConst.GL_RGBA,
                com.mojang.blaze3d.platform.GlConst.GL_FLOAT, null);
    }

    private static void useLinearFilter(TextureTarget textureTarget) {
        RenderSystem.bindTexture(textureTarget.getColorTextureId());
        GlStateManager._texParameter(com.mojang.blaze3d.platform.GlConst.GL_TEXTURE_2D,
                com.mojang.blaze3d.platform.GlConst.GL_TEXTURE_MIN_FILTER,
                com.mojang.blaze3d.platform.GlConst.GL_LINEAR);
        GlStateManager._texParameter(com.mojang.blaze3d.platform.GlConst.GL_TEXTURE_2D,
                com.mojang.blaze3d.platform.GlConst.GL_TEXTURE_MAG_FILTER,
                com.mojang.blaze3d.platform.GlConst.GL_LINEAR);
    }
}

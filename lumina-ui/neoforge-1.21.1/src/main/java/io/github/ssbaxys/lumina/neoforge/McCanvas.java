package io.github.ssbaxys.lumina.neoforge;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.ssbaxys.lumina.Lumina;
import io.github.ssbaxys.lumina.render.AbstractCanvas;
import io.github.ssbaxys.lumina.render.BlendMode;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.EntityOptions;
import io.github.ssbaxys.lumina.render.ShapePaint;
import io.github.ssbaxys.lumina.render.TextMetrics;
import io.github.ssbaxys.lumina.render.TextureRef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Бэкенд Canvas для 1.21.1. Простые прямоугольники и произвольные четырёхугольники копятся в один
 * буфер и рисуются одним вызовом до смены состояния; скруглённые фигуры и градиенты идут через SDF-шейдер.
 */
final class McCanvas extends AbstractCanvas implements ShaderQuadCanvas {
    private GuiGraphics graphics;
    private BufferBuilder quadBatch;
    private boolean scissor;
    private BlendMode blendMode = BlendMode.NORMAL;
    private final Matrix4f gradColorsA = new Matrix4f();
    private final Matrix4f gradColorsB = new Matrix4f();
    private final Map<String, ResourceLocation> locations = new HashMap<>();
    private final Map<String, Optional<ResourceLocation>> sprites = new HashMap<>();
    private final Map<String, ItemStack> items = new HashMap<>();
    /** После 3D-предмета или сущности в буфере глубины остались их пиксели (см. {@link #clearDepth()}). */
    private boolean depthDirty;
    private final McFrameCapture frames = new McFrameCapture();
    private float clipX0;
    private float clipY0;
    private float clipX1;
    private float clipY1;

    void begin(GuiGraphics graphics, int width, int height) {
        this.graphics = graphics;
        this.depthDirty = false;
        beginFrame(width, height);
    }

    void end() {
        try {
            flushQuads();
            endFrame();
        } finally {
            if (scissor) {
                graphics.disableScissor();
                scissor = false;
            }
            graphics = null;
            blendMode = BlendMode.NORMAL;
        }
    }

    /** Освободить копии кадра (экран закрыт). */
    void dispose() {
        frames.close();
    }

    @Override
    public TextMetrics textMetrics() {
        return Lumina.platform().textMetrics();
    }

    private Matrix4f pose() {
        return graphics.pose().last().pose();
    }

    // ---------------------------------------------------------------- прямоугольники (батч)

    @Override
    protected void drawQuad(float x0, float y0, float x1, float y1, int tl, int tr, int br, int bl) {
        drawFreeQuad(x0, y0, x0, y1, x1, y1, x1, y0, tl, bl, br, tr);
    }

    @Override
    protected void drawFreeQuad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3,
                                int c0, int c1, int c2, int c3) {
        if (quadBatch == null) {
            clearDepth();
            quadBatch = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        }
        Matrix4f m = pose();
        quadBatch.addVertex(m, x0, y0, 0f).setColor(c0);
        quadBatch.addVertex(m, x1, y1, 0f).setColor(c1);
        quadBatch.addVertex(m, x2, y2, 0f).setColor(c2);
        quadBatch.addVertex(m, x3, y3, 0f).setColor(c3);
    }

    private void flushQuads() {
        if (quadBatch == null) {
            return;
        }
        BufferBuilder bb = quadBatch;
        quadBatch = null;
        setupBlend();
        if (shaderClipActive()) {
            ShaderInstance clipped = LuminaShaders.clippedColor();
            if (clipped != null) {
                applyShaderClip(clipped);
                RenderSystem.setShader(() -> clipped);
                draw(bb);
                return;
            }
        }
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        draw(bb);
    }

    @Override
    protected void flushPendingQuads() {
        flushQuads();
    }

    @Override
    protected boolean supportsShaderClip() {
        return LuminaShaders.clippedColor() != null
                && LuminaShaders.roundedRect() != null
                && LuminaShaders.roundedTexture() != null;
    }

    /** 把当前 SDF 圆角遮罩写入使用 Position.xy 作为片元坐标的绘制着色器。 */
    private void applyShaderClip(ShaderInstance shader) {
        if (shader == null) {
            return;
        }
        if (!shaderClipActive()) {
            shader.safeGetUniform("ClipEnabled").set(0f);
            return;
        }
        float x0 = shaderClipX0();
        float y0 = shaderClipY0();
        float x1 = shaderClipX1();
        float y1 = shaderClipY1();
        shader.safeGetUniform("ClipEnabled").set(1f);
        shader.safeGetUniform("ClipCenter").set((x0 + x1) * 0.5f, (y0 + y1) * 0.5f);
        shader.safeGetUniform("ClipHalfSize").set((x1 - x0) * 0.5f, (y1 - y0) * 0.5f);
        shader.safeGetUniform("ClipRadii").set(shaderClipBottomRight(), shaderClipTopRight(),
                shaderClipBottomLeft(), shaderClipTopLeft());
    }

    @Override
    public void drawShaderQuad(ShaderInstance shader, float x, float y, float width, float height,
                               float u0, float v0, float u1, float v1, int tint,
                               Consumer<ShaderInstance> configure) {
        if (shader == null || width <= 0f || height <= 0f) {
            return;
        }
        // 先让 Canvas 当前的矩形裁剪生效；其中可能同步提交旧裁剪下的批处理。
        syncCanvasClip();
        flushQuads();
        clearDepth();
        float x0 = screenX(x);
        float y0 = screenY(y);
        float x1 = screenX(x + width);
        float y1 = screenY(y + height);
        applyShaderClip(shader);
        RenderSystem.setShader(() -> shader);
        // 让调用方完全控制 Sampler0；避免 VertexBuffer.drawWithShader 把 RenderSystem 中
        // 默认的 2D 纹理自动绑到单位 0（例如使用 3D 噪声纹理时）。
        // 这里必须用有效的空纹理 0，不能写 -1：立即绘制路径会把 RenderSystem 的
        // 纹理 ID 交给 glBindTexture，-1 会被驱动判为无效纹理名并刷 GL_INVALID_OPERATION。
        int previousActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int[] previousTextures = new int[4];
        for (int i = 0; i < previousTextures.length; i++) {
            previousTextures[i] = RenderSystem.getShaderTexture(i);
            RenderSystem.setShaderTexture(i, 0);
        }
        try {
            if (configure != null) {
                configure.accept(shader);
            }
            setupBlend();
            int color = Color.mulAlpha(tint, opacity());
            Matrix4f m = pose();
            BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            bb.addVertex(m, x0, y0, 0f).setUv(u0, v0).setColor(color);
            bb.addVertex(m, x0, y1, 0f).setUv(u0, v1).setColor(color);
            bb.addVertex(m, x1, y1, 0f).setUv(u1, v1).setColor(color);
            bb.addVertex(m, x1, y0, 0f).setUv(u1, v0).setColor(color);
            draw(bb);
        } finally {
            for (int i = 0; i < previousTextures.length; i++) {
                RenderSystem.setShaderTexture(i, previousTextures[i]);
            }
            GL13.glActiveTexture(previousActiveTexture);
        }
    }

    @Override
    public void flushCanvas() {
        syncCanvasClip();
        flushQuads();
    }

    @Override
    public TextureRef captureEffectFrame() {
        return frames.effectFrame();
    }

    @Override
    public TextureRef captureEffectFrameNoMip() {
        return frames.effectFrame(false);
    }

    @Override
    public boolean bindEffectFrameTexture(TextureRef frame, int textureUnit) {
        if (frame instanceof McFrameCapture.FrameTexture frameTexture) {
            RenderSystem.setShaderTexture(textureUnit, frameTexture.target().getColorTextureId());
            return true;
        }
        return false;
    }

    @Override
    public void renderEffectPass(ShaderInstance shader, RenderTarget target, TextureRef source,
                                 Consumer<ShaderInstance> configure) {
        if (shader == null || target == null || target.width <= 0 || target.height <= 0) {
            return;
        }
        // 先把当前 Canvas 的待提交内容刷到主画面，避免离屏绘制期间 Tesselator 或裁剪状态串台。
        syncCanvasClip();
        flushQuads();
        clearDepth();

        int previousFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        int[] previousViewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, previousViewport);
        int[] previousScissor = new int[4];
        GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, previousScissor);
        boolean previousScissorEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        boolean previousBlendEnabled = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean previousDepthEnabled = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean previousCullEnabled = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        int previousActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int[] previousTextures = new int[4];
        for (int i = 0; i < previousTextures.length; i++) {
            previousTextures[i] = RenderSystem.getShaderTexture(i);
        }

        try {
            target.bindWrite(true);
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glDisable(GL11.GL_CULL_FACE);
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.colorMask(true, true, true, true);
            for (int i = 0; i < previousTextures.length; i++) {
                RenderSystem.setShaderTexture(i, 0);
            }
            if (source instanceof McFrameCapture.FrameTexture frameTexture) {
                RenderSystem.setShaderTexture(0, frameTexture.target().getColorTextureId());
            }
            RenderSystem.setShader(() -> shader);
            if (configure != null) {
                configure.accept(shader);
            }
            // 通道顶点着色器直接输出 NDC；这里提交覆盖整张目标纹理的四边形。
            BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,
                    DefaultVertexFormat.POSITION_TEX_COLOR);
            bb.addVertex(-1f, -1f, 0f).setUv(0f, 0f).setColor(0xFFFFFFFF);
            bb.addVertex(-1f, 1f, 0f).setUv(0f, 1f).setColor(0xFFFFFFFF);
            bb.addVertex(1f, 1f, 0f).setUv(1f, 1f).setColor(0xFFFFFFFF);
            bb.addVertex(1f, -1f, 0f).setUv(1f, 0f).setColor(0xFFFFFFFF);
            draw(bb);
        } finally {
            for (int i = 0; i < previousTextures.length; i++) {
                RenderSystem.setShaderTexture(i, previousTextures[i]);
            }
            GL13.glActiveTexture(previousActiveTexture);
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, previousFbo);
            GlStateManager._viewport(previousViewport[0], previousViewport[1],
                    previousViewport[2], previousViewport[3]);
            GL11.glScissor(previousScissor[0], previousScissor[1],
                    previousScissor[2], previousScissor[3]);
            if (previousScissorEnabled) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            } else {
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
            }
            if (previousBlendEnabled) {
                RenderSystem.enableBlend();
            } else {
                RenderSystem.disableBlend();
            }
            if (previousDepthEnabled) {
                RenderSystem.enableDepthTest();
            } else {
                RenderSystem.disableDepthTest();
            }
            if (previousCullEnabled) {
                GL11.glEnable(GL11.GL_CULL_FACE);
            } else {
                GL11.glDisable(GL11.GL_CULL_FACE);
            }
        }
    }

    private static void draw(BufferBuilder bb) {
        MeshData mesh = bb.build();
        if (mesh != null) {
            BufferUploader.drawWithShader(mesh);
        }
    }

    // ---------------------------------------------------------------- SDF-фигуры

    @Override
    protected void drawShape(float x0, float y0, float x1, float y1, float rTL, float rTR, float rBR, float rBL,
                             int tl, int tr, int br, int bl, float stroke, float softness, ShapePaint paint) {
        ShaderInstance shader = LuminaShaders.roundedRect();
        if (shader == null) {
            if (stroke <= 0f && softness <= 0f) {
                drawQuad(x0, y0, x1, y1, tl, tr, br, bl);
            }
            return;
        }
        flushQuads();
        clearDepth();
        float hw = (x1 - x0) * 0.5f;
        float hh = (y1 - y0) * 0.5f;
        float pad = softness + 1f;
        shader.safeGetUniform("HalfSize").set(hw, hh);
        shader.safeGetUniform("Radii").set(rBR, rTR, rBL, rTL);
        shader.safeGetUniform("Params").set(stroke, softness);
        ShadowCutout cut = shadowCutout();
        if (cut != null) {
            shader.safeGetUniform("CutCenter").set(cut.centerX(), cut.centerY());
            shader.safeGetUniform("CutHalfSize").set(cut.halfWidth(), cut.halfHeight());
            shader.safeGetUniform("CutRadii").set(cut.bottomRight(), cut.topRight(), cut.bottomLeft(), cut.topLeft());
        } else {
            shader.safeGetUniform("CutHalfSize").set(0f, 0f);
        }
        applyPaint(shader, paint);
        applyShaderClip(shader);
        setupBlend();
        RenderSystem.setShader(() -> shader);
        Matrix4f m = pose();
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        bb.addVertex(m, x0 - pad, y0 - pad, 0f).setUv(-hw - pad, -hh - pad).setColor(tl);
        bb.addVertex(m, x0 - pad, y1 + pad, 0f).setUv(-hw - pad, hh + pad).setColor(bl);
        bb.addVertex(m, x1 + pad, y1 + pad, 0f).setUv(hw + pad, hh + pad).setColor(br);
        bb.addVertex(m, x1 + pad, y0 - pad, 0f).setUv(hw + pad, -hh - pad).setColor(tr);
        draw(bb);
    }

    @Override
    protected boolean supportsShapes() {
        return LuminaShaders.roundedRect() != null;
    }

    /**
     * 用 SDF 圆角遮罩直接画纹理（亮度/透明度在显示分辨率上抗锯齿），避免把圆角预先烘进纹理。
     * 块图集精灵仍走原有纹理路径；帧复制纹理（模糊/快照）按其底部原点的 V 轴翻转。
     */
    @Override
    protected boolean paintRoundedTexture(TextureRef texture, float x0, float y0, float x1, float y1,
                                          float u0, float v0, float u1, float v1,
                                          float rTL, float rTR, float rBR, float rBL, int tint) {
        ShaderInstance shader = LuminaShaders.roundedTexture();
        if (shader == null) {
            return false;
        }
        ResourceLocation location = null;
        int rawTextureId = -1;
        boolean flipV = false;
        if (texture instanceof McFrameCapture.FrameTexture frame) {
            rawTextureId = frame.target().getColorTextureId();
            flipV = true;
        } else {
            if (atlasSprite(texture) != null) {
                return false;
            }
            location = location(texture);
            if (location == null) {
                return false;
            }
        }
        float cx = (x0 + x1) * 0.5f;
        float cy = (y0 + y1) * 0.5f;
        float tv0 = flipV ? 1f - v0 : v0;
        float tv1 = flipV ? 1f - v1 : v1;
        flushQuads();
        clearDepth();
        shader.safeGetUniform("HalfSize").set((x1 - x0) * 0.5f, (y1 - y0) * 0.5f);
        shader.safeGetUniform("Radii").set(rBR, rTR, rBL, rTL);
        shader.safeGetUniform("TexRect").set(u0, tv0, u1, tv1);
        applyShaderClip(shader);
        setupBlend();
        RenderSystem.setShader(() -> shader);
        if (location != null) {
            RenderSystem.setShaderTexture(0, location);
        } else {
            RenderSystem.setShaderTexture(0, rawTextureId);
        }
        Matrix4f m = pose();
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        bb.addVertex(m, x0, y0, 0f).setUv(x0 - cx, y0 - cy).setColor(tint);
        bb.addVertex(m, x0, y1, 0f).setUv(x0 - cx, y1 - cy).setColor(tint);
        bb.addVertex(m, x1, y1, 0f).setUv(x1 - cx, y1 - cy).setColor(tint);
        bb.addVertex(m, x1, y0, 0f).setUv(x1 - cx, y0 - cy).setColor(tint);
        draw(bb);
        return true;
    }

    /**
     * 玻璃边缘折射高光：用 SDF 法线叠加多组高光，并从刚刚模糊好的背景中按法线方向取样。
     */
    @Override
    protected boolean paintGlassRim(TextureRef backdrop, float x0, float y0, float x1, float y1,
                                    float rTL, float rTR, float rBR, float rBL,
                                    float width, int tint) {
        ShaderInstance shader = LuminaShaders.glassRim();
        if (shader == null || !(backdrop instanceof McFrameCapture.FrameTexture frame)) {
            return false;
        }
        float cx = (x0 + x1) * 0.5f;
        float cy = (y0 + y1) * 0.5f;
        flushQuads();
        clearDepth();
        shader.safeGetUniform("ViewSize").set(viewWidth(), viewHeight());
        shader.safeGetUniform("ShapeCenter").set(cx, cy);
        shader.safeGetUniform("HalfSize").set((x1 - x0) * 0.5f, (y1 - y0) * 0.5f);
        shader.safeGetUniform("Radii").set(rBR, rTR, rBL, rTL);
        shader.safeGetUniform("EdgeWidth").set(width);
        setupBlend();
        RenderSystem.setShader(() -> shader);
        RenderSystem.setShaderTexture(0, frame.target().getColorTextureId());
        Matrix4f m = pose();
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        bb.addVertex(m, x0, y0, 0f).setUv(x0 - cx, y0 - cy).setColor(tint);
        bb.addVertex(m, x0, y1, 0f).setUv(x0 - cx, y1 - cy).setColor(tint);
        bb.addVertex(m, x1, y1, 0f).setUv(x1 - cx, y1 - cy).setColor(tint);
        bb.addVertex(m, x1, y0, 0f).setUv(x1 - cx, y0 - cy).setColor(tint);
        draw(bb);
        return true;
    }

    /**
     * 圆角裁剪的抗锯齿遮罩：用圆角矩形 SDF 计算覆盖率，把形状外侧恢复成裁剪前的快照。
     * 同时覆盖后端把裁剪矩形向外取整多出的那 1 个画布单位。
     */
    @Override
    protected boolean paintRoundClipMask(TextureRef snap, float x0, float y0, float x1, float y1,
                                         float rTL, float rTR, float rBR, float rBL) {
        ShaderInstance shader = LuminaShaders.roundedClip();
        if (shader == null || !(snap instanceof McFrameCapture.FrameTexture frame)) {
            return false;
        }
        float pad = CLIP_ROUND_SLOP;
        float cx = (x0 + x1) * 0.5f;
        float cy = (y0 + y1) * 0.5f;
        float qx0 = x0 - pad;
        float qy0 = y0 - pad;
        float qx1 = x1 + pad;
        float qy1 = y1 + pad;
        flushQuads();
        clearDepth();
        shader.safeGetUniform("ViewSize").set(viewWidth(), viewHeight());
        shader.safeGetUniform("ShapeCenter").set(cx, cy);
        shader.safeGetUniform("HalfSize").set((x1 - x0) * 0.5f, (y1 - y0) * 0.5f);
        shader.safeGetUniform("Radii").set(rBR, rTR, rBL, rTL);
        setupBlend();
        RenderSystem.setShader(() -> shader);
        RenderSystem.setShaderTexture(0, frame.target().getColorTextureId());
        Matrix4f m = pose();
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        bb.addVertex(m, qx0, qy0, 0f).setUv(qx0 - cx, qy0 - cy).setColor(0xFFFFFFFF);
        bb.addVertex(m, qx0, qy1, 0f).setUv(qx0 - cx, qy1 - cy).setColor(0xFFFFFFFF);
        bb.addVertex(m, qx1, qy1, 0f).setUv(qx1 - cx, qy1 - cy).setColor(0xFFFFFFFF);
        bb.addVertex(m, qx1, qy0, 0f).setUv(qx1 - cx, qy0 - cy).setColor(0xFFFFFFFF);
        draw(bb);
        return true;
    }

    private void applyPaint(ShaderInstance shader, ShapePaint p) {
        if (p == null || p.kind() == ShapePaint.VERTEX) {
            shader.safeGetUniform("GradMode").set(0f, 0f, 0f, 0f);
            return;
        }
        shader.safeGetUniform("GradMode").set((float) p.kind(), (float) p.stopCount(), (float) p.space(),
                p.repeating() ? 1f : 0f);
        shader.safeGetUniform("GradGeom").set(p.geometry(0), p.geometry(1), p.geometry(2), p.geometry(3));
        shader.safeGetUniform("GradExtra").set(p.offset(), 0f, 0f, 0f);
        shader.safeGetUniform("GradColorsA").set(stopColors(p, 0, gradColorsA));
        shader.safeGetUniform("GradColorsB").set(stopColors(p, 4, gradColorsB));
        shader.safeGetUniform("GradStopsA").set(p.position(0), p.position(1), p.position(2), p.position(3));
        shader.safeGetUniform("GradStopsB").set(p.position(4), p.position(5), p.position(6), p.position(7));
    }

    /** Четыре опоры в матрицу: столбец i — RGBA опоры {@code first + i} (JOML хранит по столбцам). */
    private static Matrix4f stopColors(ShapePaint p, int first, Matrix4f out) {
        return out.set(
                p.color(first, 0), p.color(first, 1), p.color(first, 2), p.color(first, 3),
                p.color(first + 1, 0), p.color(first + 1, 1), p.color(first + 1, 2), p.color(first + 1, 3),
                p.color(first + 2, 0), p.color(first + 2, 1), p.color(first + 2, 2), p.color(first + 2, 3),
                p.color(first + 3, 0), p.color(first + 3, 1), p.color(first + 3, 2), p.color(first + 3, 3));
    }

    // ---------------------------------------------------------------- смешивание

    @Override
    protected void applyBlendMode(BlendMode mode) {
        flushQuads();
        blendMode = mode;
        if (mode == BlendMode.NORMAL) {
            RenderSystem.defaultBlendFunc();
        }
    }

    private void setupBlend() {
        RenderSystem.enableBlend();
        switch (blendMode) {
            case ADD -> RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            case MULTIPLY -> RenderSystem.blendFuncSeparate(
                    GlStateManager.SourceFactor.DST_COLOR, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                    GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            case SCREEN -> RenderSystem.blendFuncSeparate(
                    GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_COLOR,
                    GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            default -> RenderSystem.defaultBlendFunc();
        }
    }

    // ---------------------------------------------------------------- текст и текстуры

    @Override
    protected void drawTextImpl(String text, float x, float y, float scale, int argb, boolean shadow) {
        flushQuads();
        clearDepth();
        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(x, y, 0f);
        if (scale != 1f) {
            pose.scale(scale, scale, 1f);
        }
        graphics.drawString(LuminaFonts.current(), text, 0, 0, argb, shadow);
        pose.popPose();
        graphics.flush();
        if (text.indexOf('§') >= 0) {
            // Подчёркивание и зачёркивание шрифт кладёт чуть выше z=0: следующий слой иначе под ними.
            depthDirty = true;
        }
    }

    @Override
    protected void drawTextureQuadImpl(TextureRef texture, float x0, float y0, float x1, float y1,
                                       float x2, float y2, float x3, float y3,
                                       float u0, float v0, float u1, float v1,
                                       float u2, float v2, float u3, float v3, int tint) {
        if (texture instanceof McFrameCapture.FrameTexture frame) {
            // копия кадра: у OpenGL V растёт снизу вверх
            v0 = 1f - v0;
            v1 = 1f - v1;
            v2 = 1f - v2;
            v3 = 1f - v3;
            flushQuads();
            RenderSystem.setShaderTexture(0, frame.target().getColorTextureId());
        } else {
            ResourceLocation location = null;
            TextureAtlasSprite sprite = atlasSprite(texture);
            if (sprite != null) {
                // Текстура из атласа блоков: кадр анимации выбирает сама игра, поэтому номер кадра полосы
                // отбрасывается, а обрезка внутри кадра сохраняется.
                int frames = (int) Math.max(1L, sprite.contents().getUniqueFrames().count());
                float base = (float) Math.floor(Math.min(Math.min(v0, v1), Math.min(v2, v3)) * frames + 1e-3f);
                float a0 = v0 * frames - base;
                float a1 = v1 * frames - base;
                float a2 = v2 * frames - base;
                float a3 = v3 * frames - base;
                if (inUnit(u0) && inUnit(u1) && inUnit(u2) && inUnit(u3) && inUnit(a0) && inUnit(a1) && inUnit(a2) && inUnit(a3)) {
                    float su = sprite.getU1() - sprite.getU0();
                    float sv = sprite.getV1() - sprite.getV0();
                    u0 = sprite.getU0() + u0 * su;
                    u1 = sprite.getU0() + u1 * su;
                    u2 = sprite.getU0() + u2 * su;
                    u3 = sprite.getU0() + u3 * su;
                    v0 = sprite.getV0() + a0 * sv;
                    v1 = sprite.getV0() + a1 * sv;
                    v2 = sprite.getV0() + a2 * sv;
                    v3 = sprite.getV0() + a3 * sv;
                    location = InventoryMenu.BLOCK_ATLAS;
                }
            }
            if (location == null) {
                location = location(texture);
            }
            if (location == null) {
                return;
            }
            flushQuads();
            RenderSystem.setShaderTexture(0, location);
        }
        clearDepth();
        setupBlend();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        Matrix4f m = pose();
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        bb.addVertex(m, x0, y0, 0f).setUv(u0, v0).setColor(tint);
        bb.addVertex(m, x1, y1, 0f).setUv(u1, v1).setColor(tint);
        bb.addVertex(m, x2, y2, 0f).setUv(u2, v2).setColor(tint);
        bb.addVertex(m, x3, y3, 0f).setUv(u3, v3).setColor(tint);
        draw(bb);
    }

    private static boolean inUnit(float v) {
        return v >= -1e-3f && v <= 1.001f;
    }

    /**
     * Спрайт атласа блоков для текстуры вида {@code мод:textures/block/имя.png} или {@code null}.
     * Анимированные текстуры (огонь, вода, лава) как отдельный файл дают только полосу кадров; из атласа
     * они приходят уже анимированными и с учётом ресурспаков.
     */
    private TextureAtlasSprite atlasSprite(TextureRef texture) {
        Optional<ResourceLocation> name = sprites.computeIfAbsent(texture.id(), id -> {
            int colon = id.indexOf(':');
            int at = colon + 1;
            if (colon <= 0 || !id.startsWith("textures/", at) || !id.endsWith(".png")) {
                return Optional.empty();
            }
            try {
                return Optional.ofNullable(ResourceLocation.tryBuild(id.substring(0, colon), id.substring(at + 9, id.length() - 4)));
            } catch (RuntimeException e) {
                return Optional.empty();
            }
        });
        if (name.isEmpty()) {
            return null;
        }
        TextureAtlasSprite sprite = Minecraft.getInstance().getModelManager().getAtlas(InventoryMenu.BLOCK_ATLAS)
                .getSprite(name.get());
        return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation()) ? null : sprite;
    }

    private ResourceLocation location(TextureRef texture) {
        if (texture instanceof McTexture tex) {
            return tex.location();
        }
        return locations.computeIfAbsent(texture.id(), ResourceLocation::tryParse);
    }

    @Override
    protected void drawItemImpl(String itemId, float x, float y, float size) {
        ItemStack stack = items.computeIfAbsent(itemId, id -> {
            ResourceLocation rl = ResourceLocation.tryParse(id);
            return rl == null ? ItemStack.EMPTY : new ItemStack(BuiltInRegistries.ITEM.get(rl));
        });
        renderStack(stack, x, y, size);
    }

    @Override
    protected void drawItemImpl(String itemId, float x, float y, float size, boolean glint) {
        if (!glint) {
            drawItemImpl(itemId, x, y, size);
            return;
        }
        renderStack(McModels.stack(itemId, true), x, y, size);
    }

    /** Настоящая стопка из меню: модель по компонентам (зелья, головы, крашеная броня) и перелив — как у игры. */
    @Override
    protected void drawPlatformItemImpl(Object platformStack, String itemId, float x, float y, float size, boolean glint) {
        if (platformStack instanceof ItemStack stack) {
            renderStack(stack, x, y, size);
        } else {
            super.drawPlatformItemImpl(platformStack, itemId, x, y, size, glint);
        }
    }

    private void renderStack(ItemStack stack, float x, float y, float size) {
        if (stack.isEmpty()) {
            return;
        }
        flushQuads();
        clearDepth();
        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(x, y, 0f);
        pose.scale(size / 16f, size / 16f, 1f);
        graphics.renderItem(stack, 0, 0);
        pose.popPose();
        graphics.flush();
        depthDirty = true;
    }

    @Override
    protected void drawItem3dImpl(String itemId, float x, float y, float size, float yaw, float pitch, boolean glint) {
        flushQuads();
        // Крупная модель уходит по глубине и за z=0: чужая глубина под ней (фон экрана) её бы обрезала.
        depthDirty = true;
        clearDepth();
        McModels.drawItem3d(graphics, itemId, glint, x, y, size, yaw, pitch);
        depthDirty = true;
    }

    @Override
    protected void drawEntityImpl(String entityTypeId, float x, float y, float size, float yaw, float pitch,
                                  EntityOptions options) {
        flushQuads();
        // Крупная модель уходит по глубине и за z=0: чужая глубина под ней (фон экрана) её бы обрезала.
        depthDirty = true;
        clearDepth();
        McModels.drawEntity(graphics, entityTypeId, x, y, size, yaw, pitch, options);
        depthDirty = true;
    }

    /**
     * Предметы рисуются на z=150, сущности около z=50, а текст — на z=0 с проверкой глубины, поэтому без
     * очистки число поверх предмета (количество в слоте) пропало бы. Глубина нужна только внутри одной модели,
     * так что перед следующим текстом или моделью буфер глубины очищается (в пределах текущего клипа).
     */
    private void clearDepth() {
        if (depthDirty) {
            depthDirty = false;
            graphics.flush();
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        }
    }

    // ---------------------------------------------------------------- клип

    @Override
    protected void applyClip(float x0, float y0, float x1, float y1) {
        flushQuads();
        graphics.flush();
        if (scissor) {
            graphics.disableScissor();
        }
        graphics.enableScissor((int) Math.floor(x0), (int) Math.floor(y0), (int) Math.ceil(x1), (int) Math.ceil(y1));
        scissor = true;
        clipX0 = x0;
        clipY0 = y0;
        clipX1 = x1;
        clipY1 = y1;
    }

    @Override
    protected void clearClip() {
        flushQuads();
        graphics.flush();
        if (scissor) {
            graphics.disableScissor();
            scissor = false;
        }
    }

    // ---------------------------------------------------------------- копии кадра (размытие, маски)

    @Override
    protected TextureRef captureBackdrop(float radius) {
        if (!frames.blurAvailable()) {
            return null;
        }
        float scale = (float) Minecraft.getInstance().getWindow().getGuiScale();
        return capture(-1, radius * scale);
    }

    @Override
    protected boolean backdropBlurAvailable() {
        return frames.blurAvailable();
    }

    @Override
    protected TextureRef captureSnapshot(int slot) {
        return frames.snapshotsAvailable() ? capture(slot, 0f) : null;
    }

    @Override
    protected int snapshotSlots() {
        return frames.snapshotsAvailable() ? McFrameCapture.SLOTS : 0;
    }

    /**
     * Дорисовать накопленное, снять ножницы (они режут и копирование), скопировать кадр и вернуть клип.
     * {@code slot} &lt; 0 — размытая копия.
     */
    private TextureRef capture(int slot, float radius) {
        flushQuads();
        graphics.flush();
        boolean hadScissor = scissor;
        if (scissor) {
            graphics.disableScissor();
            scissor = false;
        }
        try {
            return slot < 0 ? frames.blurred(radius) : frames.snapshot(slot);
        } finally {
            RenderSystem.defaultBlendFunc();
            if (hadScissor) {
                applyClip(clipX0, clipY0, clipX1, clipY1);
            }
        }
    }
}

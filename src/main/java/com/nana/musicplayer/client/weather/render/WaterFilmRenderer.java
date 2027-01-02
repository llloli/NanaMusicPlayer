package com.nana.musicplayer.client.weather.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.client.weather.water.WaterFilmSimulation;
import io.github.ssbaxys.lumina.neoforge.ShaderQuadCanvas;
import io.github.ssbaxys.lumina.render.TextureRef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.function.Consumer;

/**
 * 屏幕水痕的多通道渲染器。
 *
 * <p>场景层先绘制雨天薄雾：只抓取背景层（尚未绘制标题栏和主内容 UI），按雾气擦除场
 * 做轻微模糊后覆盖背景，主内容随后绘制在上层，因此不会被模糊。</p>
 *
 * <p>前景水痕每帧顺序：静态装饰水珠高度缓存（按需刷新）→ 镜头高度场 FBO → 玻璃高度场/
 * 湿润场 FBO（叠加静态装饰层）→ 抓取主画面 → 玻璃光学合成 FBO → 镜头光学合成 FBO →
 * 窗口内 Rain Compositor。镜头和玻璃各自只上传一份粒子状态纹理；
 * GPU 以 SDF smooth union 计算高度和覆盖率，玻璃和镜头光学通道分两步做折射、反射、
 * 菲涅耳和色散，镜头层直接采样玻璃合成结果，形成真实的先后光学深度。镜头高度场和
 * 玻璃合成图会生成 Mipmap，用于小镜头水滴的景深虚化。最后合成通道做窗口圆角裁切并
 * 补齐随法线变化的高光。</p>
 *
 * <p>粒子高度场是主要性能开销，因此镜头/玻璃高度场按 1152×648、896×504 的上限
 * 随屏幕宽高比缩放；光学与最终合成仍使用主画面分辨率。4K 屏幕会提高水珠目标数量，
 * 高度场分辨率上限保证粒子循环量仍可控。高度场和玻璃合成图只生成前 4 级 Mipmap，
 * 足够小镜头水滴的景深采样。静态装饰珠不再并入低分辨率动态玻璃场，而是使用独立的
 * 1536×864 高度场在玻璃光学和最终合成中单独采样，避免微小水珠被缩成亚像素。</p>
 */
public final class WaterFilmRenderer {
    private static final ResourceLocation LENS_FIELD_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_lens_field");
    private static final ResourceLocation GLASS_FIELD_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_glass_field");
    private static final ResourceLocation STATIC_FIELD_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_static_field");
    private static final ResourceLocation GLASS_OPTICAL_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_optical_glass");
    private static final ResourceLocation LENS_OPTICAL_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_optical_lens");
    private static final ResourceLocation COMPOSITOR_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_film");
    private static final ResourceLocation FOG_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_fog");
    private static final ResourceLocation BLUR_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_blur");

    // 两个粒子高度场是性能瓶颈：限制其分辨率，光学和合成仍保持主画面分辨率。
    private static final int LENS_FIELD_MAX_WIDTH = 1152;
    private static final int LENS_FIELD_MAX_HEIGHT = 648;
    private static final int GLASS_FIELD_MAX_WIDTH = 896;
    private static final int GLASS_FIELD_MAX_HEIGHT = 504;
    // 静态装饰珠独立于低分辨率动态玻璃场，用更高分辨率保留亚像素微珠。
    private static final int STATIC_FIELD_MAX_WIDTH = 1536;
    private static final int STATIC_FIELD_MAX_HEIGHT = 864;

    private static volatile ShaderInstance lensFieldShader;
    private static volatile ShaderInstance glassFieldShader;
    private static volatile ShaderInstance staticFieldShader;
    private static volatile ShaderInstance glassOpticalShader;
    private static volatile ShaderInstance lensOpticalShader;
    private static volatile ShaderInstance compositorShader;
    private static volatile ShaderInstance fogShader;
    private static volatile ShaderInstance blurShader;

    private static WaterFilmTarget lensTarget;
    private static WaterFilmTarget glassTarget;
    private static WaterFilmTarget staticTarget;
    private static WaterFilmTarget glassOpticalTarget;
    private static WaterFilmTarget opticalTarget;
    private static WaterFilmTarget fogBlurTargetA;
    private static WaterFilmTarget fogBlurTargetB;
    private static int lensParticleTexture;
    private static int glassParticleTexture;
    private static int staticParticleTexture;
    private static int wetnessTexture;
    private static int mistTexture;
    private static boolean staticFieldInvalid = true;
    private static long renderedStaticRevision = Long.MIN_VALUE;
    private static float lastStaticRenderTime = -100f;
    private static boolean renderFailed;
    /** 所有水痕状态上传共用一块持久 direct buffer，避免每帧把 Java 堆数组交给原生驱动。 */
    private static FloatBuffer uploadScratch;
    private static boolean unpackStateWarned;

    private static final float[] LENS_PARTICLES =
            new float[WaterFilmSimulation.LENS_CAPACITY * 8];
    private static final float[] GLASS_PARTICLES =
            new float[WaterFilmSimulation.GLASS_CAPACITY * 8];
    private static final float[] STATIC_PARTICLES =
            new float[WaterFilmSimulation.STATIC_CAPACITY * 4];
    private static final float[] WETNESS =
            new float[WaterFilmSimulation.WETNESS_SIZE * WaterFilmSimulation.WETNESS_SIZE];
    private static final float[] MIST =
            new float[WaterFilmSimulation.MIST_SIZE * WaterFilmSimulation.MIST_SIZE];

    private WaterFilmRenderer() {
    }

    public static void registerShader(RegisterShadersEvent event) {
        register(event, LENS_FIELD_ID, instance -> lensFieldShader = instance);
        register(event, GLASS_FIELD_ID, instance -> glassFieldShader = instance);
        register(event, STATIC_FIELD_ID, instance -> staticFieldShader = instance);
        register(event, GLASS_OPTICAL_ID, instance -> glassOpticalShader = instance);
        register(event, LENS_OPTICAL_ID, instance -> lensOpticalShader = instance);
        register(event, COMPOSITOR_ID, instance -> compositorShader = instance);
        register(event, FOG_ID, instance -> fogShader = instance);
        register(event, BLUR_ID, instance -> blurShader = instance);
    }

    private static void register(RegisterShadersEvent event, ResourceLocation id,
                                 Consumer<ShaderInstance> setter) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(), id,
                    DefaultVertexFormat.POSITION_TEX_COLOR), setter);
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[weather] water film pass shader {} failed: {}",
                    id, error.toString());
        }
    }

    public static boolean available() {
        return lensFieldShader != null && glassFieldShader != null
                && staticFieldShader != null && glassOpticalShader != null
                && lensOpticalShader != null && compositorShader != null
                && fogShader != null && blurShader != null;
    }

    /**
     * 在场景层绘制雨天薄雾：此时背景层和天气场景已经提交，但标题栏/主内容 UI 还没绘制。
     * 抓帧后先做横向/纵向分离式高斯模糊，再按擦除场混合清晰背景与模糊背景，随后绘制的
     * UI 保持清晰。分离式密集采样避免稀疏大核产生重影，也避免 mip LOD 的像素网格。
     */
    public static boolean renderFog(ShaderQuadCanvas canvas, WaterFilmSimulation simulation,
                                    float film, float width, float height) {
        if (renderFailed || film <= 0.001f || !available()
                || canvas == null || simulation == null || !simulation.initialized()
                || width <= 0f || height <= 0f) {
            return false;
        }
        try {
            Minecraft minecraft = Minecraft.getInstance();
            RenderTarget main = minecraft.getMainRenderTarget();
            if (main == null || main.width <= 0 || main.height <= 0) {
                return false;
            }
            ensureTargets(main, main.width, main.height);
            ensureTextures();
            simulation.fillMist(MIST);
            uploadMist();
            canvas.flushCanvas();
            // 雾气高斯只采样第 0 级背景，不必为这次抓帧再生成一套 Mipmap。
            TextureRef background = canvas.captureEffectFrameNoMip();
            if (background == null) {
                return false;
            }

            // 先做横向、再做纵向的分离式高斯；两个模糊目标都为半分辨率，
            // 用密集采样核消除大半径下的重影，同时避免低 LOD mipmap 的像素网格。
            float frameHeight = main.height;
            canvas.renderEffectPass(blurShader, fogBlurTargetA, background, instance -> {
                instance.safeGetUniform("Direction").set(1f, 0f);
                instance.safeGetUniform("Resolution").set(
                        (float) fogBlurTargetA.width, (float) fogBlurTargetA.height);
                instance.safeGetUniform("FrameHeight").set(frameHeight);
                instance.safeGetUniform("SampleScale").set(1f);
            });
            canvas.renderEffectPass(blurShader, fogBlurTargetB, null, instance -> {
                instance.safeGetUniform("Direction").set(0f, 1f);
                instance.safeGetUniform("Resolution").set(
                        (float) fogBlurTargetB.width, (float) fogBlurTargetB.height);
                instance.safeGetUniform("FrameHeight").set(frameHeight);
                instance.safeGetUniform("SampleScale").set(0.5f);
                RenderSystem.setShaderTexture(0, fogBlurTargetA.getColorTextureId());
            });

            canvas.drawShaderQuad(fogShader, 0f, 0f, width, height,
                    0f, 0f, 1f, 1f, 0xFFFFFFFF, instance -> {
                        instance.safeGetUniform("Film").set(film);
                        if (!canvas.bindEffectFrameTexture(background, 0)) {
                            RenderSystem.setShaderTexture(0, 0);
                        }
                        RenderSystem.setShaderTexture(1, mistTexture);
                        RenderSystem.setShaderTexture(2, fogBlurTargetB.getColorTextureId());
                    });
            return true;
        } catch (Throwable error) {
            renderFailed = true;
            NanaMusicPlayer.LOGGER.warn("[weather] water fog render failed: {}", error.toString());
            return false;
        }
    }

    /**
     * 提交一帧水痕。{@code width}/{@code height} 是主界面窗口的逻辑宽高，用于最终
     * 合成四边形；高度场和光学离屏目标使用主画面分辨率。
     */
    public static boolean render(ShaderQuadCanvas canvas, WaterFilmSimulation simulation,
                                 float film, float width, float height) {
        if (renderFailed || film <= 0.001f || !available()
                || canvas == null || simulation == null || !simulation.initialized()) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget main = minecraft.getMainRenderTarget();
        if (main == null || main.width <= 0 || main.height <= 0) {
            return false;
        }
        int screenWidth = main.width;
        int screenHeight = main.height;
        try {
            ensureTargets(main, screenWidth, screenHeight);
            ensureTextures();

            int lensCount = simulation.writeLensParticles(LENS_PARTICLES);
            int glassCount = simulation.writeGlassParticles(GLASS_PARTICLES);
            int staticCount = simulation.writeStaticParticles(STATIC_PARTICLES);
            simulation.fillWetness(WETNESS);
            uploadLensParticles();
            uploadGlassParticles();
            uploadStaticParticles();
            uploadWetness();
            float aspect = simulation.aspect();
            float time = simulation.time();

            // 静态装饰珠数量多但几乎不变，缓存成独立高分辨率高度场；只有被吸收/
            // 补充或分辨率变化时才重画，且最多每 0.50 秒刷新一次，避免每帧重跑上千次 SDF。
            long staticRevision = simulation.staticRevision();
            if (staticFieldInvalid || (staticRevision != renderedStaticRevision
                    && (time - lastStaticRenderTime >= 0.50f
                    || renderedStaticRevision == Long.MIN_VALUE))) {
                canvas.renderEffectPass(staticFieldShader, staticTarget, null, instance -> {
                    instance.safeGetUniform("Count").set(staticCount);
                    instance.safeGetUniform("Aspect").set(aspect);
                    instance.safeGetUniform("Resolution").set(
                            (float) staticTarget.width, (float) staticTarget.height);
                    RenderSystem.setShaderTexture(0, staticParticleTexture);
                });
                renderedStaticRevision = staticRevision;
                lastStaticRenderTime = time;
                staticFieldInvalid = false;
            }

            // 1. 镜头模拟：镜头水滴高度场，同时生成 mip 供小水滴虚化使用。
            canvas.renderEffectPass(lensFieldShader, lensTarget, null, instance -> {
                instance.safeGetUniform("Count").set(lensCount);
                instance.safeGetUniform("Aspect").set(aspect);
                instance.safeGetUniform("Time").set(time);
                instance.safeGetUniform("Resolution").set(
                        (float) lensTarget.width, (float) lensTarget.height);
                RenderSystem.setShaderTexture(0, lensParticleTexture);
            });
            generateMipmaps(lensTarget, 2);

            // 2. 玻璃模拟：玻璃水滴高度场、湿润场。
            canvas.renderEffectPass(glassFieldShader, glassTarget, null, instance -> {
                instance.safeGetUniform("Count").set(glassCount);
                instance.safeGetUniform("Aspect").set(aspect);
                instance.safeGetUniform("Time").set(time);
                instance.safeGetUniform("Resolution").set(
                        (float) glassTarget.width, (float) glassTarget.height);
                RenderSystem.setShaderTexture(0, glassParticleTexture);
                RenderSystem.setShaderTexture(1, wetnessTexture);
            });

            // 3. 抓取当前主画面作为玻璃层折射环境；Canvas 批处理在前两个 pass 前已经提交。
            TextureRef frame = canvas.captureEffectFrame();
            if (frame == null) {
                return false;
            }

            // 4. 玻璃光学合成：主画面 + 玻璃折射/反射/湿润。
            canvas.renderEffectPass(glassOpticalShader, glassOpticalTarget, frame, instance -> {
                instance.safeGetUniform("Aspect").set(aspect);
                instance.safeGetUniform("Film").set(film);
                RenderSystem.setShaderTexture(1, glassTarget.getColorTextureId());
                RenderSystem.setShaderTexture(2, staticTarget.getColorTextureId());
            });
            generateMipmaps(glassOpticalTarget, 3);

            // 5. 镜头光学合成：在玻璃合成结果上继续折射，实现真正的“先玻璃、后镜头”。
            canvas.renderEffectPass(lensOpticalShader, opticalTarget, null, instance -> {
                instance.safeGetUniform("Aspect").set(aspect);
                instance.safeGetUniform("Film").set(film);
                RenderSystem.setShaderTexture(0, glassOpticalTarget.getColorTextureId());
                RenderSystem.setShaderTexture(1, lensTarget.getColorTextureId());
            });

            // 6. Rain Compositor：最终窗口裁切 + 法线高光。
            canvas.drawShaderQuad(compositorShader, 0f, 0f, width, height,
                    0f, 0f, 1f, 1f, 0xFFFFFFFF, instance -> {
                        instance.safeGetUniform("Aspect").set(aspect);
                        instance.safeGetUniform("Film").set(film);
                        RenderSystem.setShaderTexture(0, opticalTarget.getColorTextureId());
                        RenderSystem.setShaderTexture(1, lensTarget.getColorTextureId());
                        RenderSystem.setShaderTexture(2, glassTarget.getColorTextureId());
                        RenderSystem.setShaderTexture(3, staticTarget.getColorTextureId());
                    });
            return true;
        } catch (Throwable error) {
            renderFailed = true;
            NanaMusicPlayer.LOGGER.warn("[weather] water film render failed: {}", error.toString());
            return false;
        }
    }

    private static void ensureTargets(RenderTarget main, int width, int height) {
        if (lensTarget == null) {
            lensTarget = new WaterFilmTarget();
            glassTarget = new WaterFilmTarget();
            staticTarget = new WaterFilmTarget();
            glassOpticalTarget = new WaterFilmTarget();
            opticalTarget = new WaterFilmTarget();
            fogBlurTargetA = new WaterFilmTarget();
            fogBlurTargetB = new WaterFilmTarget();
        }
        int[] lensSize = fieldSize(width, height,
                LENS_FIELD_MAX_WIDTH, LENS_FIELD_MAX_HEIGHT);
        int[] glassSize = fieldSize(width, height,
                GLASS_FIELD_MAX_WIDTH, GLASS_FIELD_MAX_HEIGHT);
        int[] staticSize = fieldSize(width, height,
                STATIC_FIELD_MAX_WIDTH, STATIC_FIELD_MAX_HEIGHT);
        boolean resized = false;
        if (lensTarget.width != lensSize[0] || lensTarget.height != lensSize[1]) {
            lensTarget.resize(lensSize[0], lensSize[1], false);
            resized = true;
        }
        if (glassTarget.width != glassSize[0] || glassTarget.height != glassSize[1]) {
            glassTarget.resize(glassSize[0], glassSize[1], false);
            resized = true;
        }
        if (staticTarget.width != staticSize[0] || staticTarget.height != staticSize[1]) {
            staticTarget.resize(staticSize[0], staticSize[1], false);
            staticFieldInvalid = true;
            resized = true;
        }
        if (glassOpticalTarget.width != width || glassOpticalTarget.height != height) {
            glassOpticalTarget.resize(width, height, false);
            resized = true;
        }
        if (opticalTarget.width != width || opticalTarget.height != height) {
            opticalTarget.resize(width, height, false);
            resized = true;
        }
        int blurWidth = Math.max(1, width / 2);
        int blurHeight = Math.max(1, height / 2);
        if (fogBlurTargetA.width != blurWidth || fogBlurTargetA.height != blurHeight) {
            fogBlurTargetA.resize(blurWidth, blurHeight, false);
            resized = true;
        }
        if (fogBlurTargetB.width != blurWidth || fogBlurTargetB.height != blurHeight) {
            fogBlurTargetB.resize(blurWidth, blurHeight, false);
            resized = true;
        }
        if (resized) {
            // RenderTarget.resize 结束时会把 FBO 绑到 0；这里恢复到主画面，Canvas 后续
            // 画布状态才不会错位。
            main.bindWrite(true);
        }
    }

    /** 保持屏幕宽高比，同时限制高度场目标的最大宽高，控制粒子循环的像素数。 */
    private static int[] fieldSize(int screenWidth, int screenHeight,
                                   int maxWidth, int maxHeight) {
        float scale = Math.min(1f, Math.min(
                maxWidth / (float) Math.max(1, screenWidth),
                maxHeight / (float) Math.max(1, screenHeight)));
        return new int[]{
                Math.max(1, Math.round(screenWidth * scale)),
                Math.max(1, Math.round(screenHeight * scale))
        };
    }

    private static void ensureTextures() {
        if (lensParticleTexture != 0) {
            return;
        }
        int previousActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            lensParticleTexture = createFloatTexture(WaterFilmSimulation.LENS_CAPACITY, 2,
                    GL30.GL_RGBA32F, GL11.GL_RGBA, GL11.GL_NEAREST);
            glassParticleTexture = createFloatTexture(WaterFilmSimulation.GLASS_CAPACITY, 2,
                    GL30.GL_RGBA32F, GL11.GL_RGBA, GL11.GL_NEAREST);
            staticParticleTexture = createFloatTexture(WaterFilmSimulation.STATIC_CAPACITY, 1,
                    GL30.GL_RGBA32F, GL11.GL_RGBA, GL11.GL_NEAREST);
            wetnessTexture = createFloatTexture(WaterFilmSimulation.WETNESS_SIZE,
                    WaterFilmSimulation.WETNESS_SIZE, GL30.GL_R32F, GL11.GL_RED, GL11.GL_LINEAR);
            mistTexture = createFloatTexture(WaterFilmSimulation.MIST_SIZE,
                    WaterFilmSimulation.MIST_SIZE, GL30.GL_R32F, GL11.GL_RED, GL11.GL_LINEAR);
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
            GL13.glActiveTexture(previousActive);
        }
    }

    private static int createFloatTexture(int width, int height, int internalFormat,
                                          int format, int filter) {
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, width, height, 0,
                format, GL11.GL_FLOAT, (java.nio.FloatBuffer) null);
        return id;
    }

    private static void uploadLensParticles() {
        uploadFloatTexture(lensParticleTexture, LENS_PARTICLES,
                WaterFilmSimulation.LENS_CAPACITY, 2, GL11.GL_RGBA);
    }

    private static void uploadGlassParticles() {
        uploadFloatTexture(glassParticleTexture, GLASS_PARTICLES,
                WaterFilmSimulation.GLASS_CAPACITY, 2, GL11.GL_RGBA);
    }

    private static void uploadStaticParticles() {
        uploadFloatTexture(staticParticleTexture, STATIC_PARTICLES,
                WaterFilmSimulation.STATIC_CAPACITY, 1, GL11.GL_RGBA);
    }

    private static void uploadWetness() {
        uploadFloatTexture(wetnessTexture, WETNESS,
                WaterFilmSimulation.WETNESS_SIZE, WaterFilmSimulation.WETNESS_SIZE, GL11.GL_RED);
    }

    private static void uploadMist() {
        uploadFloatTexture(mistTexture, MIST, WaterFilmSimulation.MIST_SIZE,
                WaterFilmSimulation.MIST_SIZE, GL11.GL_RED);
    }

    /**
     * 为镜头高度场和玻璃合成图生成 mip：镜头层用于小水滴轮廓/背景虚化，玻璃合成图
     * 用于镜头折射时对已经玻璃折射后的画面做景深模糊。
     */
    private static void generateMipmaps(WaterFilmTarget target, int maxLevel) {
        int previousActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, target.getColorTextureId());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER,
                    GL11.GL_LINEAR_MIPMAP_LINEAR);
            // 小镜头高度场最多使用 1.4 级 LOD，只需第 0~2 级；玻璃合成图的镜头
            // 景深最多使用 2.7 级，生成第 0~3 级。
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, maxLevel);
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
            GL13.glActiveTexture(previousActive);
        }
    }

    private static void uploadFloatTexture(int texture, float[] data,
                                           int width, int height, int format) {
        RenderSystem.assertOnRenderThread();
        if (width <= 0 || height <= 0 || data == null) {
            throw new IllegalArgumentException("Invalid water film upload: "
                    + width + "x" + height + " data=" + (data == null ? -1 : data.length));
        }
        int channels = format == GL11.GL_RED ? 1 : 4;
        int required = width * height * channels;
        if (data.length < required) {
            throw new IllegalArgumentException("Water film upload data too small: need "
                    + required + " floats, got " + data.length);
        }
        int previousActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        // 其他渲染链可能留下像素解包 PBO/行跨度状态；客户端内存上传必须先恢复默认值，
        // 否则驱动会把数组地址当成 PBO 偏移，可能在 nvoglv64 内部直接崩溃。
        int previousPbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        int previousRowLength = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
        int previousSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
        int previousSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
        int previousAlignment = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
        boolean customUnpack = previousPbo != 0 || previousRowLength != 0
                || previousSkipPixels != 0 || previousSkipRows != 0
                || previousAlignment != 4;
        try {
            if (customUnpack) {
                if (!unpackStateWarned) {
                    unpackStateWarned = true;
                    NanaMusicPlayer.LOGGER.warn(
                            "[weather] reset non-default GL unpack state before texture upload: "
                                    + "pbo={}, rowLength={}, skipPixels={}, skipRows={}, alignment={}",
                            previousPbo, previousRowLength, previousSkipPixels,
                            previousSkipRows, previousAlignment);
                }
                if (previousPbo != 0) {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                }
                GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
                GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            }
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            FloatBuffer buffer = uploadScratch(required);
            buffer.clear();
            buffer.put(data, 0, required);
            buffer.flip();
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, width, height,
                    format, GL11.GL_FLOAT, buffer);
        } finally {
            if (customUnpack) {
                GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, previousAlignment);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, previousSkipRows);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, previousSkipPixels);
                GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, previousRowLength);
                if (previousPbo != 0) {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, previousPbo);
                }
            }
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
            GL13.glActiveTexture(previousActive);
        }
    }

    private static FloatBuffer uploadScratch(int floats) {
        if (uploadScratch == null || uploadScratch.capacity() < floats) {
            if (uploadScratch != null) {
                MemoryUtil.memFree(uploadScratch);
            }
            uploadScratch = MemoryUtil.memAllocFloat(floats);
        }
        return uploadScratch;
    }

    /** 主界面关闭时释放离屏目标与粒子纹理；着色器实例由资源重载生命周期管理。 */
    public static void dispose() {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(WaterFilmRenderer::dispose);
            return;
        }
        try {
            if (lensTarget != null) {
                lensTarget.destroyBuffers();
            }
            if (glassTarget != null) {
                glassTarget.destroyBuffers();
            }
            if (staticTarget != null) {
                staticTarget.destroyBuffers();
            }
            if (glassOpticalTarget != null) {
                glassOpticalTarget.destroyBuffers();
            }
            if (opticalTarget != null) {
                opticalTarget.destroyBuffers();
            }
            if (fogBlurTargetA != null) {
                fogBlurTargetA.destroyBuffers();
            }
            if (fogBlurTargetB != null) {
                fogBlurTargetB.destroyBuffers();
            }
            if (lensParticleTexture != 0) {
                GL11.glDeleteTextures(lensParticleTexture);
            }
            if (glassParticleTexture != 0) {
                GL11.glDeleteTextures(glassParticleTexture);
            }
            if (staticParticleTexture != 0) {
                GL11.glDeleteTextures(staticParticleTexture);
            }
            if (wetnessTexture != 0) {
                GL11.glDeleteTextures(wetnessTexture);
            }
            if (mistTexture != 0) {
                GL11.glDeleteTextures(mistTexture);
            }
        } finally {
            lensTarget = null;
            glassTarget = null;
            staticTarget = null;
            glassOpticalTarget = null;
            opticalTarget = null;
            fogBlurTargetA = null;
            fogBlurTargetB = null;
            lensParticleTexture = 0;
            glassParticleTexture = 0;
            staticParticleTexture = 0;
            wetnessTexture = 0;
            mistTexture = 0;
            staticFieldInvalid = true;
            renderedStaticRevision = Long.MIN_VALUE;
            lastStaticRenderTime = -100f;
            renderFailed = false;
        }
    }
}

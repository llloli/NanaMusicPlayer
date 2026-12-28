package com.nana.musicplayer.client.weather.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.nana.musicplayer.NanaMusicPlayer;
import io.github.ssbaxys.lumina.neoforge.ShaderQuadCanvas;
import io.github.ssbaxys.lumina.render.Canvas;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 天气场景层的体积云渲染器。
 *
 * <p>使用一个 64³ 的周期性三维噪声纹理，在片元着色器里从云底下方仰视水平云层，
 * 用带轻微透视的摄像机射线穿过有厚度的云体做 20 步 raymarching。纹理 R 通道是 Perlin 梯度 fBm 云团大形，G 通道是 Worley 云泡，
 * B 通道是高频梯度细节，A 通道是额外的 3D Worley 内部空洞。主光线同时采样不同尺度、
 * 不同风速的 base/detail 噪声，沿太阳方向额外做 3 步密度采样得到自阴影，再用
 * Henyey-Greenstein 相位函数做前向散射和银边。全程直接在主画布上绘制，不抓取帧快照，
 * 也不创建离屏渲染目标。</p>
 */
public final class VolumetricCloudRenderer {
    private static final ResourceLocation SHADER_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "cloud_volumetric");
    private static final int VOLUME_SIZE = 64;
    private static final long BASE_SEED = 0x4E414E41564F4C31L;
    private static final long PUFF_SEED = 0x4E414E41564F4C32L;
    private static final long DETAIL_SEED = 0x4E414E41564F4C33L;
    private static final long HOLE_SEED = 0x4E414E41564F4C34L;

    private static volatile ShaderInstance shader;
    private static int volumeTexture;
    private static boolean volumeFailed;
    private static final AtomicBoolean NOISE_STARTED = new AtomicBoolean();
    private static volatile byte[] generatedVolume;
    private static volatile boolean generationFailed;

    private VolumetricCloudRenderer() {
    }

    /** 在客户端启动时后台生成三维噪声，避免第一次打开播放器时卡住渲染线程。 */
    public static void prepareNoise() {
        if (!NOISE_STARTED.compareAndSet(false, true)) {
            return;
        }
        Thread thread = new Thread(() -> {
            try {
                generatedVolume = generateVolume(VOLUME_SIZE);
            } catch (Throwable error) {
                generationFailed = true;
                NanaMusicPlayer.LOGGER.warn("[weather] volumetric cloud noise generation failed: {}",
                        error.toString());
            }
        }, "NanaMusicPlayer-CloudVolume");
        thread.setDaemon(true);
        thread.start();
    }

    public static void registerShader(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(), SHADER_ID,
                    DefaultVertexFormat.POSITION_TEX_COLOR), instance -> shader = instance);
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[weather] volumetric cloud shader failed: {}", error.toString());
        }
    }

    /**
     * 在 Canvas 局部坐标下绘制体积云带。
     *
     * @param clearWeight    晴天薄云通道
     * @param overcastWeight 阴天厚云通道
     * @param snowMix        阴云中属于降雪的白色混合比例（0..1）
     * @param lightningFlash 落雷闪光强度（0..1）
     * @param night          夜晚程度（0..1）；只让晴天云在夜晚变暗、变蓝
     * @param time           云的累计时间（秒）
     * @param wind           当前风权重（0..1）
     * @param offsetX/Y/Z    本次打开界面时随机选定的云场相位
     */
    public static void render(Canvas canvas, float x, float y, float width, float height,
                              float time, float clearWeight, float overcastWeight,
                              float snowMix, float lightningFlash, float night, float wind,
                              float offsetX, float offsetY, float offsetZ) {
        if (clearWeight <= 0.001f && overcastWeight <= 0.001f) {
            return;
        }
        if (!(canvas instanceof ShaderQuadCanvas target)) {
            return;
        }
        ShaderInstance current = shader;
        if (current == null) {
            return;
        }
        int texture = ensureVolumeTexture();
        if (texture == 0) {
            return;
        }
        float aspect = width / Math.max(1f, height);
        target.drawShaderQuad(current, x, y, width, height, 0f, 0f, 1f, 1f, 0xFFFFFFFF, instance -> {
            instance.safeGetUniform("CloudTime").set(time);
            instance.safeGetUniform("ClearWeight").set(clearWeight);
            instance.safeGetUniform("OvercastWeight").set(overcastWeight);
            instance.safeGetUniform("SnowMix").set(snowMix);
            instance.safeGetUniform("LightningFlash").set(lightningFlash);
            instance.safeGetUniform("Night").set(night);
            instance.safeGetUniform("CloudAspect").set(aspect);
            instance.safeGetUniform("Wind").set(wind);
            instance.safeGetUniform("CloudOffset").set(offsetX, offsetY, offsetZ);
            // 三维体积噪声直接绑定到纹理单位 0。ShaderQuadCanvas 会把默认 2D Sampler0
            // 置空，避免立即绘制路径覆盖这次绑定。
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, texture);
        });
    }

    private static int ensureVolumeTexture() {
        if (volumeTexture != 0) {
            return volumeTexture;
        }
        if (volumeFailed) {
            return 0;
        }
        if (!NOISE_STARTED.get()) {
            prepareNoise();
        }
        if (generationFailed) {
            volumeFailed = true;
            return 0;
        }
        byte[] volume = generatedVolume;
        if (volume == null) {
            // 后台线程还没生成完；本轮先不画云，下一帧再尝试上传。
            return 0;
        }
        generatedVolume = null;
        try {
            int previousUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            int previousBinding = GL11.glGetInteger(GL12.GL_TEXTURE_BINDING_3D);
            int id = GL11.glGenTextures();
            ByteBuffer buffer = MemoryUtil.memAlloc(volume.length);
            try {
                GL11.glBindTexture(GL12.GL_TEXTURE_3D, id);
                GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
                GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
                GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_WRAP_R, GL11.GL_REPEAT);
                GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                buffer.put(volume).flip();
                GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8,
                        VOLUME_SIZE, VOLUME_SIZE, VOLUME_SIZE, 0,
                        GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buffer);
            } finally {
                MemoryUtil.memFree(buffer);
                GL11.glBindTexture(GL12.GL_TEXTURE_3D, previousBinding);
                GL13.glActiveTexture(previousUnit);
            }
            volumeTexture = id;
            return id;
        } catch (Throwable error) {
            volumeFailed = true;
            NanaMusicPlayer.LOGGER.warn("[weather] volumetric cloud noise texture failed: {}", error.toString());
            return 0;
        }
    }

    /**
     * 生成 RGBA 四路三维噪声：
     * R = Perlin 风格梯度 fBm 云团大形，G = Worley 云泡，B = 高频梯度细节，
     * A = 另一组更小尺度的 3D Worley，供云体内部空洞和蓬松侵蚀使用。
     * 每个通道都由多个周期性格点叠加，纹理在 x/y/z 三个方向都能无缝循环。
     */
    private static byte[] generateVolume(int size) {
        // 大形和云泡只保留较低的几个倍频，避免从云底到云顶叠出大量碎噪声；
        // 高频细节仍然由 B 通道以及着色器里的 detail 采样提供。
        float[] base = generateGradientChannel(size, BASE_SEED,
                new int[]{4, 8, 16}, new float[]{1f, 0.5f, 0.25f});
        float[] puffs = generateWorleyChannel(size, PUFF_SEED,
                new int[]{4, 8, 16}, new float[]{1f, 0.5f, 0.25f});
        float[] detail = generateGradientChannel(size, DETAIL_SEED,
                new int[]{16, 32, 64}, new float[]{1f, 0.5f, 0.25f});
        float[] holes = generateWorleyChannel(size, HOLE_SEED,
                new int[]{8, 16, 32}, new float[]{1f, 0.5f, 0.25f});

        byte[] volume = new byte[size * size * size * 4];
        for (int i = 0; i < base.length; i++) {
            int offset = i * 4;
            volume[offset] = (byte) Math.round(base[i] * 255f);
            volume[offset + 1] = (byte) Math.round(puffs[i] * 255f);
            volume[offset + 2] = (byte) Math.round(detail[i] * 255f);
            volume[offset + 3] = (byte) Math.round(holes[i] * 255f);
        }
        return volume;
    }

    private static float[] generateWorleyChannel(int size, long seed, int[] cellCounts, float[] weights) {
        int length = size * size * size;
        float[] result = new float[length];
        long octaveSeed = seed;
        int[] baseX = new int[size];
        int[] baseY = new int[size];
        int[] baseZ = new int[size];
        float[] coordX = new float[size];
        float[] coordY = new float[size];
        float[] coordZ = new float[size];
        for (int octave = 0; octave < cellCounts.length; octave++) {
            int cells = cellCounts[octave];
            Random random = new Random(octaveSeed);
            octaveSeed = octaveSeed * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L;
            int cellVolume = cells * cells * cells;
            float[] points = new float[cellVolume * 3];
            for (int i = 0; i < points.length; i++) {
                points[i] = random.nextFloat();
            }
            for (int i = 0; i < size; i++) {
                float coordinate = (i + 0.5f) * cells / size;
                int cell = (int) Math.floor(coordinate);
                baseX[i] = cell;
                baseY[i] = cell;
                baseZ[i] = cell;
                coordX[i] = coordinate;
                coordY[i] = coordinate;
                coordZ[i] = coordinate;
            }
            float weight = weights[octave];
            for (int z = 0; z < size; z++) {
                int bz = baseZ[z];
                float pz = coordZ[z];
                for (int y = 0; y < size; y++) {
                    int by = baseY[y];
                    float py = coordY[y];
                    int out = (z * size + y) * size;
                    for (int x = 0; x < size; x++) {
                        int bx = baseX[x];
                        float px = coordX[x];
                        float nearest = Float.POSITIVE_INFINITY;
                        for (int dz = -1; dz <= 1; dz++) {
                            int nz = wrapCell(bz + dz, cells);
                            for (int dy = -1; dy <= 1; dy++) {
                                int ny = wrapCell(by + dy, cells);
                                for (int dx = -1; dx <= 1; dx++) {
                                    int nx = wrapCell(bx + dx, cells);
                                    int point = ((nz * cells + ny) * cells + nx) * 3;
                                    float offX = bx + dx + points[point] - px;
                                    float offY = by + dy + points[point + 1] - py;
                                    float offZ = bz + dz + points[point + 2] - pz;
                                    float distance = offX * offX + offY * offY + offZ * offZ;
                                    if (distance < nearest) {
                                        nearest = distance;
                                    }
                                }
                            }
                        }
                        float puff = 1f - (float) Math.sqrt(nearest);
                        if (puff > 0f) {
                            result[out + x] += Math.min(1f, puff) * weight;
                        }
                    }
                }
            }
        }
        normalize(result);
        return result;
    }

    private static int wrapCell(int value, int cells) {
        int wrapped = value % cells;
        return wrapped < 0 ? wrapped + cells : wrapped;
    }

    /**
     * 生成周期性三维梯度噪声（Perlin 风格），多个倍频叠加后作为 fBm 云场。
     * 每个格点保存随机单位梯度，在八个格点之间做五次平滑插值，纹理在 x/y/z 方向循环无接缝。
     */
    private static float[] generateGradientChannel(int size, long seed, int[] cellCounts, float[] weights) {
        int length = size * size * size;
        float[] result = new float[length];
        long octaveSeed = seed;
        for (int octave = 0; octave < cellCounts.length; octave++) {
            int cells = cellCounts[octave];
            Random random = new Random(octaveSeed);
            octaveSeed = octaveSeed * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L;
            int cellVolume = cells * cells * cells;
            float[] gradients = new float[cellVolume * 3];
            for (int i = 0; i < cellVolume; i++) {
                float gx = random.nextFloat() * 2f - 1f;
                float gy = random.nextFloat() * 2f - 1f;
                float gz = random.nextFloat() * 2f - 1f;
                float len = (float) Math.sqrt(gx * gx + gy * gy + gz * gz);
                if (len < 1e-4f) {
                    gx = 1f;
                    gy = 0f;
                    gz = 0f;
                    len = 1f;
                }
                float inv = 1f / len;
                gradients[i * 3] = gx * inv;
                gradients[i * 3 + 1] = gy * inv;
                gradients[i * 3 + 2] = gz * inv;
            }

            int[] x0 = new int[size];
            int[] x1 = new int[size];
            float[] fx = new float[size];
            float[] fadeX = new float[size];
            int[] y0 = new int[size];
            int[] y1 = new int[size];
            float[] fy = new float[size];
            float[] fadeY = new float[size];
            int[] z0 = new int[size];
            int[] z1 = new int[size];
            float[] fz = new float[size];
            float[] fadeZ = new float[size];
            fillGradientAxis(size, cells, x0, x1, fx, fadeX);
            fillGradientAxis(size, cells, y0, y1, fy, fadeY);
            fillGradientAxis(size, cells, z0, z1, fz, fadeZ);

            float weight = weights[octave];
            int plane = cells * cells;
            for (int z = 0; z < size; z++) {
                int z0Base = z0[z] * plane;
                int z1Base = z1[z] * plane;
                float fzValue = fz[z];
                float fzBack = fzValue - 1f;
                float fadeZValue = fadeZ[z];
                int rowBase = z * size * size;
                for (int y = 0; y < size; y++) {
                    int y0Base = y0[y] * cells;
                    int y1Base = y1[y] * cells;
                    float fyValue = fy[y];
                    float fyBack = fyValue - 1f;
                    float fadeYValue = fadeY[y];
                    int out = rowBase + y * size;
                    for (int x = 0; x < size; x++) {
                        int ix0 = x0[x];
                        int ix1 = x1[x];
                        float fxValue = fx[x];
                        float fxBack = fxValue - 1f;
                        float fadeXValue = fadeX[x];

                        float d000 = gradientDot(gradients, z0Base + y0Base + ix0,
                                fxValue, fyValue, fzValue);
                        float d100 = gradientDot(gradients, z0Base + y0Base + ix1,
                                fxBack, fyValue, fzValue);
                        float d010 = gradientDot(gradients, z0Base + y1Base + ix0,
                                fxValue, fyBack, fzValue);
                        float d110 = gradientDot(gradients, z0Base + y1Base + ix1,
                                fxBack, fyBack, fzValue);
                        float d001 = gradientDot(gradients, z1Base + y0Base + ix0,
                                fxValue, fyValue, fzBack);
                        float d101 = gradientDot(gradients, z1Base + y0Base + ix1,
                                fxBack, fyValue, fzBack);
                        float d011 = gradientDot(gradients, z1Base + y1Base + ix0,
                                fxValue, fyBack, fzBack);
                        float d111 = gradientDot(gradients, z1Base + y1Base + ix1,
                                fxBack, fyBack, fzBack);

                        float a00 = d000 + (d100 - d000) * fadeXValue;
                        float a10 = d010 + (d110 - d010) * fadeXValue;
                        float a01 = d001 + (d101 - d001) * fadeXValue;
                        float a11 = d011 + (d111 - d011) * fadeXValue;
                        float b0 = a00 + (a10 - a00) * fadeYValue;
                        float b1 = a01 + (a11 - a01) * fadeYValue;
                        result[out + x] += (b0 + (b1 - b0) * fadeZValue) * weight;
                    }
                }
            }
        }
        normalize(result);
        return result;
    }

    private static float gradientDot(float[] gradients, int cell, float dx, float dy, float dz) {
        int i = cell * 3;
        return gradients[i] * dx + gradients[i + 1] * dy + gradients[i + 2] * dz;
    }

    private static void fillGradientAxis(int size, int cells, int[] i0, int[] i1,
                                         float[] frac, float[] fade) {
        for (int i = 0; i < size; i++) {
            float coordinate = (i + 0.5f) * cells / size;
            int cell = (int) Math.floor(coordinate);
            float t = coordinate - cell;
            i0[i] = cell % cells;
            i1[i] = (cell + 1) % cells;
            frac[i] = t;
            fade[i] = t * t * t * (t * (t * 6f - 15f) + 10f);
        }
    }

    private static void normalize(float[] values) {
        float min = Float.POSITIVE_INFINITY;
        float max = Float.NEGATIVE_INFINITY;
        for (float value : values) {
            if (value < min) {
                min = value;
            }
            if (value > max) {
                max = value;
            }
        }
        float span = max - min;
        if (span <= 1e-5f) {
            return;
        }
        float scale = 1f / span;
        for (int i = 0; i < values.length; i++) {
            values[i] = (values[i] - min) * scale;
        }
    }
}

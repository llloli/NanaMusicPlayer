package com.nana.musicplayer.client.weather.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.nana.musicplayer.NanaMusicPlayer;
import io.github.ssbaxys.lumina.neoforge.ShaderQuadCanvas;
import io.github.ssbaxys.lumina.render.TextureRef;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

/**
 * 屏幕水痕的全屏着色器。
 *
 * <p>网格雨滴场、锯齿波粘滞-滑动、高度场有限差分法线、折射和光影都在
 * {@code water_film} 片元着色器里完成；这里只负责注册和提交一次全窗口四边形。
 * 抓帧纹理带 Mipmap，拖尾按 LOD 采样背景即可呈现模糊，无需多次采样。</p>
 */
public final class WaterFilmRenderer {
    private static final ResourceLocation SHADER_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_film");
    private static volatile ShaderInstance shader;

    private WaterFilmRenderer() {
    }

    public static void registerShader(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(), SHADER_ID,
                    DefaultVertexFormat.POSITION_TEX_COLOR), instance -> shader = instance);
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[weather] water film shader failed: {}", error.toString());
        }
    }

    public static boolean available() {
        return shader != null;
    }

    /**
     * 用一张全窗口四边形绘制屏幕水痕。
     *
     * @param time 水痕动画时间（秒）
     * @param film 水痕通道权重 0..1
     * @param seed 本次打开主界面时生成的随机种子
     */
    public static boolean render(ShaderQuadCanvas target, TextureRef frame, float time,
                                 float film, float seed, float width, float height) {
        ShaderInstance current = shader;
        if (current == null || frame == null || width <= 0f || height <= 0f) {
            return false;
        }
        target.drawShaderQuad(current, 0f, 0f, width, height,
                0f, 0f, 1f, 1f, 0xFFFFFFFF, instance -> {
                    instance.safeGetUniform("Time").set(time);
                    instance.safeGetUniform("Film").set(film);
                    instance.safeGetUniform("Seed").set(seed);
                    target.bindEffectFrameTexture(frame, 0);
                });
        return true;
    }
}

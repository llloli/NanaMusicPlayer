package com.nana.musicplayer.client.weather.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.nana.musicplayer.NanaMusicPlayer;
import io.github.ssbaxys.lumina.neoforge.ShaderQuadCanvas;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.TextureRef;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

import java.util.List;

/**
 * 屏幕水痕的光学绘制器。
 *
 * <p>每颗水珠是一个包围盒四边形，由 water_drop 着色器在片元里生成水滴轮廓、折射背景、
 * 按菲涅耳叠加反射/边缘亮边和光照高光；每条滑落拖尾也是包围盒四边形，左右边界由
 * 关于 u 的二次曲线拟合，由 water_trail 着色器做同样的折射/反射和透明着色。
 * 背景只在每一帧开始绘制水痕前抓取一次，抓帧结果只用于水痕的光学采样，
 * 不参与圆角裁剪或 A/B 快照。</p>
 */
public final class WaterFilmRenderer {
    private static final ResourceLocation SHADER_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_drop");
    private static final ResourceLocation TRAIL_SHADER_ID =
            ResourceLocation.fromNamespaceAndPath(NanaMusicPlayer.MODID, "water_trail");
    /** 着色器里 X_MARGIN 的同步值：四边形比身体宽出的余量。 */
    public static final float X_MARGIN = 1.4f;

    private static volatile ShaderInstance shader;
    private static volatile ShaderInstance trailShader;

    private WaterFilmRenderer() {
    }

    public static void registerShader(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(), SHADER_ID,
                    DefaultVertexFormat.POSITION_TEX_COLOR), instance -> shader = instance);
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[weather] water drop shader failed: {}", error.toString());
        }
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(), TRAIL_SHADER_ID,
                    DefaultVertexFormat.POSITION_TEX_COLOR), instance -> trailShader = instance);
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[weather] water trail shader failed: {}", error.toString());
        }
    }

    public static boolean available() {
        return shader != null && trailShader != null;
    }

    /**
     * 用当前帧抓取纹理绘制所有水痕拖尾。拖尾的左右边界由拟合出的二次曲线表示，
     * 所以宽度和路径都随物理轨迹变化，并且在着色器里同样参与折射、反射和高光。
     */
    public static void renderTrails(ShaderQuadCanvas target, TextureRef frame, List<OpticalTrail> trails) {
        ShaderInstance current = trailShader;
        if (current == null || frame == null) {
            return;
        }
        for (OpticalTrail trail : trails) {
            float left = trail.x() - trail.width() * 0.5f;
            float top = trail.y() - trail.height() * 0.5f;
            target.drawShaderQuad(current, left, top, trail.width(), trail.height(),
                    0f, 0f, 1f, 1f, 0xFFFFFFFF, instance -> {
                        instance.safeGetUniform("TrailLeft").set(
                                trail.leftA(), trail.leftB(), trail.leftC());
                        instance.safeGetUniform("TrailRight").set(
                                trail.rightA(), trail.rightB(), trail.rightC());
                        instance.safeGetUniform("TrailAlpha").set(
                                trail.alphaTop(), trail.alphaBottom());
                        target.bindEffectFrameTexture(frame, 0);
                    });
        }
    }

    /**
     * 用当前帧抓取纹理绘制所有水珠。返回 false 表示着色器未就绪，调用方回退到网格绘制。
     */
    public static boolean renderDrops(ShaderQuadCanvas target, TextureRef frame, List<OpticalDrop> drops) {
        ShaderInstance current = shader;
        if (current == null || frame == null) {
            return false;
        }
        for (OpticalDrop drop : drops) {
            if (drop.alpha() <= 0.002f) {
                continue;
            }
            float left = drop.x() - drop.width() * X_MARGIN * 0.5f;
            float top = drop.y() - drop.height() * 0.5f;
            int tint = Color.withAlpha(0xFFFFFFFF, drop.alpha());
            target.drawShaderQuad(current, left, top,
                    drop.width() * X_MARGIN, drop.height(), 0f, 0f, 1f, 1f, tint, instance -> {
                        instance.safeGetUniform("ShapeA").set(drop.topExponent(),
                                drop.bottomExponent(), drop.topFactor(), drop.centerAmplitude());
                        instance.safeGetUniform("ShapeB").set(drop.centerAmplitude2(),
                                drop.irregularPhase(), drop.irregularPhase2(), drop.centerPhase());
                        instance.safeGetUniform("ShapeC").set(drop.centerPhase2(),
                                drop.shapeWobbleAmplitude(), drop.shapeWobblePhase(), drop.lean());
                        target.bindEffectFrameTexture(frame, 0);
                    });
        }
        return true;
    }

    /**
     * 一条拖尾的光学参数。x/y 是拖尾包围盒中心；width/height 是包围盒尺寸。
     * 左右边界分别是关于 u（0=旧尾端、1=新头端）的二次曲线，系数已按包围盒归一化。
     */
    public record OpticalTrail(
            float x, float y, float width, float height,
            float leftA, float leftB, float leftC,
            float rightA, float rightB, float rightC,
            float alphaTop, float alphaBottom) {
    }

    /**
     * 一颗水珠的光学参数。x/y 是水珠中心；width/height 已包含形变，但仍是归一化轮廓的包围尺寸。
     */
    public record OpticalDrop(
            float x, float y, float width, float height,
            float topExponent, float bottomExponent, float topFactor,
            float centerAmplitude, float centerAmplitude2,
            float irregularPhase, float irregularPhase2,
            float centerPhase, float centerPhase2,
            float shapeWobbleAmplitude, float shapeWobblePhase, float lean,
            float alpha) {
    }
}

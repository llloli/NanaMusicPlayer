package io.github.ssbaxys.lumina.neoforge;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import io.github.ssbaxys.lumina.Lumina;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

import java.io.IOException;
import java.io.UncheckedIOException;

/** SDF-шейдер скруглённых фигур, теней и обводок (общий GLSL лежит в ресурсах ядра). */
public final class LuminaShaders {
    private static ShaderInstance roundedRect;
    private static ShaderInstance roundedClip;
    private static ShaderInstance roundedTexture;
    private static ShaderInstance glassRim;
    private static ShaderInstance clippedColor;

    private LuminaShaders() {
    }

    /** {@code null}, пока ресурсы не загружены: тогда Canvas рисует обычные прямоугольники. */
    public static ShaderInstance roundedRect() {
        return roundedRect;
    }

    /** SDF-маска скруглённого клипа с антиалиасингом; {@code null} — используется запасной путь. */
    public static ShaderInstance roundedClip() {
        return roundedClip;
    }

    /** 圆角纹理的 SDF 抗锯齿着色器；{@code null} 时退回分条裁剪。 */
    public static ShaderInstance roundedTexture() {
        return roundedTexture;
    }

    /** 玻璃边缘折射高光着色器；{@code null} 时退回渐变描边。 */
    public static ShaderInstance glassRim() {
        return glassRim;
    }

    /** 带 SDF 圆角遮罩的普通位置/颜色四边形着色器；{@code null} 时退回原版位置颜色着色器。 */
    public static ShaderInstance clippedColor() {
        return clippedColor;
    }

    static void register(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(Lumina.MOD_ID, "rounded_rect"), DefaultVertexFormat.POSITION_TEX_COLOR),
                    shader -> roundedRect = shader);
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(Lumina.MOD_ID, "rounded_clip"), DefaultVertexFormat.POSITION_TEX_COLOR),
                    shader -> roundedClip = shader);
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(Lumina.MOD_ID, "rounded_texture"), DefaultVertexFormat.POSITION_TEX_COLOR),
                    shader -> roundedTexture = shader);
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(Lumina.MOD_ID, "glass_rim"), DefaultVertexFormat.POSITION_TEX_COLOR),
                    shader -> glassRim = shader);
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(Lumina.MOD_ID, "clipped_color"), DefaultVertexFormat.POSITION_COLOR),
                    shader -> clippedColor = shader);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to load Lumina UI shaders", e);
        }
    }
}

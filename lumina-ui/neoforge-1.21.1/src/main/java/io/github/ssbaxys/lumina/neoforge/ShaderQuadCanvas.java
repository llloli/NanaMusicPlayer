package io.github.ssbaxys.lumina.neoforge;

import com.mojang.blaze3d.pipeline.RenderTarget;
import io.github.ssbaxys.lumina.render.TextureRef;
import net.minecraft.client.renderer.ShaderInstance;

import java.util.function.Consumer;

/**
 * NeoForge Canvas 的可选扩展：由调用方提供 ShaderInstance，在当前 Canvas 的变换、矩形裁剪、
 * SDF 圆角遮罩和混合模式下绘制一个带 UV/颜色的四边形。
 *
 * <p>调用方必须使用 {@code DefaultVertexFormat.POSITION_TEX_COLOR} 创建着色器，并在
 * {@code configure} 中设置自定义 uniform / 纹理。圆角遮罩的
 * {@code ClipEnabled / ClipCenter / ClipHalfSize / ClipRadii} uniform 由后端自动写入；
 * 着色器需要使用 {@code Position.xy} 作为片元坐标才能参与遮罩。</p>
 *
 * <p>绘制期间 Sampler0 的默认 2D 纹理会置为有效的空纹理 0，调用方应在 {@code configure} 中自行绑定
 * （2D 纹理用 {@code RenderSystem.setShaderTexture(0, ...)}，3D 纹理直接绑定到纹理单位 0）。
 * 绘制结束后后端会恢复原来的 Sampler0 状态。</p>
 */
public interface ShaderQuadCanvas {
    /**
     * 在 Canvas 局部坐标 {@code x, y, width, height} 下绘制一个四边形。
     *
     * @param shader    使用 POSITION_TEX_COLOR 顶点格式的着色器
     * @param u0,v0,u1,v1 贴图 UV
     * @param tint      顶点颜色（后端会自动乘上 Canvas 当前透明度）
     * @param configure shader 已绑定后的自定义 uniform / 纹理设置，可为 null
     */
    void drawShaderQuad(ShaderInstance shader, float x, float y, float width, float height,
                        float u0, float v0, float u1, float v1, int tint,
                        Consumer<ShaderInstance> configure);

    /**
     * 把当前画布的待提交批处理立即刷到主画面，但不进行离屏绘制或裁剪栈切换。
     * 供需要在抓帧前确保所有背景内容已经落盘的通道使用。
     */
    void flushCanvas();

    /**
     * 抓取当前主画面，供自定义光学着色器按屏幕 UV 采样。使用独立于圆角/裁剪快照槽的
     * 帧目标，不会改写裁剪栈持有的快照；返回的 TextureRef 只在当前这一帧有效。
     * 帧纹理带 Mipmap，可在着色器里用 {@code textureLod} 按层级采样做低成本模糊。
     *
     * @return 帧纹理；后端不支持或抓取失败时返回 null
     */
    TextureRef captureEffectFrame();

    /** 只抓取当前主画面的第 0 级纹理，不生成 Mipmap；供不依赖 LOD 的后处理使用。 */
    TextureRef captureEffectFrameNoMip();

    /**
     * 把 {@link #captureEffectFrame()} 返回的帧纹理绑定到指定纹理单元。
     * 只能在着色器绘制回调里调用，绘制结束后由 Canvas 恢复自己的纹理状态。
     */
    boolean bindEffectFrameTexture(TextureRef frame, int textureUnit);

    /**
     * 把当前画布先刷到主画面，然后用一个全屏四边形绘制到指定离屏目标。
     *
     * <p>该接口供多通道后处理使用：例如水痕先渲染镜头/玻璃高度场，再在光学通道中读取抓帧。
     * {@code shader} 的顶点着色器应直接使用 {@code Position.xy} 作为 NDC 坐标（不要乘
     * {@code ModelViewMat/ProjMat}）。{@code source} 若非空，会先绑定到 Sampler0；其余纹理由
     * {@code configure} 自行绑定。目标会关闭混合和深度测试，避免离屏结果与旧内容混在一起。
     * 返回前会恢复调用前的帧缓冲、视口、裁剪、混合与 Shader 纹理绑定。</p>
     */
    void renderEffectPass(ShaderInstance shader, RenderTarget target, TextureRef source,
                          Consumer<ShaderInstance> configure);
}

package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextureRef;
import io.github.ssbaxys.lumina.widget.Widget;

/**
 * 窗口背景图，由 Widget 手工绘制，圆角始终通过 Canvas 的 SDF 圆角纹理遮罩完成
 * （通用的 {@link Image} 控件按样式做圆角在这里不起作用）。
 */
final class BackgroundLayer extends Widget<BackgroundLayer> {
    private TextureRef texture;
    private float aspect;
    private Radii radii = Radii.all(5f);

    BackgroundLayer(TextureRef texture, float aspect) {
        super("background-layer");
        this.texture = texture;
        this.aspect = aspect > 0f ? aspect : 1f;
        setHitTestable(false);
    }

    void texture(TextureRef value) {
        this.texture = value;
    }

    /** 新图片、新宽高比：沿用旧宽高比会把画面拉伸。 */
    void aspect(float value) {
        this.aspect = value > 0f ? value : 1f;
    }

    void radii(Radii value) {
        if (value != null) {
            this.radii = value;
        }
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        // 圆角必须走 rounded_texture 的 SDF：旧分条裁剪会在四角多切像素，
        // 而 clipRoundRect 的快照恢复会在底边直线处恢复出一条背景色细缝。
        float w = width();
        float h = height();
        if (texture == null || w <= 0f || h <= 0f) {
            return;
        }
        // 与 Image.Fit.COVER 相同的 UV 裁剪，保证画面比例不变。
        float u0 = 0f;
        float v0 = 0f;
        float u1 = 1f;
        float v1 = 1f;
        float box = w / h;
        if (aspect > box) {
            float visible = box / aspect;
            u0 = (1f - visible) / 2f;
            u1 = 1f - u0;
        } else {
            float visible = aspect / box;
            v0 = (1f - visible) / 2f;
            v1 = 1f - v0;
        }
        canvas.drawTextureRoundedAA(texture, 0f, 0f, w, h,
                u0, v0, u1, v1, radii, 0xFFFFFFFF);
    }
}

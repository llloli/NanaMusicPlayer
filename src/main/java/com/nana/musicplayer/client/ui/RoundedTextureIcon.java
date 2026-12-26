package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextureRef;
import io.github.ssbaxys.lumina.widget.Widget;

/**
 * 在绘制纹理时用 SDF 做圆角的图标（播放栏封面、头像、二维码共用）。
 *
 * <p>不用容器的 {@code clip-rounded}：那条路径会在绘制子元素前截取整帧快照、之后按圆角把快照回填到
 * 形状外侧；封面这类动态子节点出现后，快照回填会把容器自己的底色带到封面边缘，看起来像背景下移或
 * 封面外围出现矩形错位。这里直接对纹理做圆角遮罩，容器只保留矩形裁剪。</p>
 */
final class RoundedTextureIcon extends Widget<RoundedTextureIcon> {
    private final TextureRef texture;
    private final Radii radii;

    RoundedTextureIcon(TextureRef texture, float boxSize, Radii radii) {
        super("icon");
        this.texture = texture;
        this.radii = radii == null ? Radii.ZERO : radii;
        size(boxSize, boxSize);
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        canvas.drawTextureRoundedAA(texture,
                padding().left(), padding().top(),
                width() - padding().horizontal(),
                height() - padding().vertical(),
                0f, 0f, 1f, 1f, radii, Color.WHITE);
    }
}

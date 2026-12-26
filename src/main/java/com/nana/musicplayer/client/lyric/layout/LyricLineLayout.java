package com.nana.musicplayer.client.lyric.layout;

import com.nana.musicplayer.client.lyric.font.ShapedGlyph;
import com.nana.musicplayer.client.lyric.font.ShapedLine;

import java.util.ArrayList;
import java.util.List;

/** 把 {@link ShapedLine} 转换为一行绘制所需的像素位置。 */
public final class LyricLineLayout {

    /**
     * 按字体图集的 bbox 约定定位的字形四边形：
     * {@code left = pen + offsetX + bboxXMin - margin}。
     */
    public record PlacedGlyph(ShapedGlyph shaped, float leftX, float widthPx, float advancePx) {
    }

    /** 已布局的一行，字形原点相对于该行左边缘。 */
    public record Layout(List<PlacedGlyph> glyphs, float totalWidthPx, float sizePx) {
    }

    private LyricLineLayout() {
    }

    public static Layout layout(ShapedLine line, float sizePx, float letterSpacingPx) {
        List<ShapedGlyph> shapedGlyphs = line.glyphs();
        int count = shapedGlyphs.size();
        float totalWidth = Math.max(0, count - 1) * letterSpacingPx;
        for (ShapedGlyph glyph : shapedGlyphs) {
            totalWidth += line.advanceEm(glyph) * sizePx;
        }

        float pen = 0f;
        List<PlacedGlyph> placed = new ArrayList<>(count);
        for (ShapedGlyph glyph : shapedGlyphs) {
            var info = glyph.info();
            float advance = line.advanceEm(glyph) * sizePx;
            float offset = glyph.offsetXFontUnits() / (float) line.unitsPerEm() * sizePx;
            // 与图集字形绘制一致：四边形从 bbox 最小值开始（包含字形的左侧边距），
            // 然后按带 padding 的图集宽度延伸。
            float left = pen + offset + info.bboxXMinEm() * sizePx - info.marginEm() * sizePx;
            float width = info.widthEm() * sizePx;
            placed.add(new PlacedGlyph(glyph, left, width, advance));
            pen += advance + letterSpacingPx;
        }
        return new Layout(placed, totalWidth, sizePx);
    }
}

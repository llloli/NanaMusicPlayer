package com.nana.musicplayer.client.lyric.font;

import java.util.List;

/** 已整形的行：视觉顺序的字形，以及布局所需的字体度量。 */
public record ShapedLine(
        List<ShapedGlyph> glyphs,
        int totalWidthFontUnits,
        int unitsPerEm,
        String fontId) {

    public float totalWidthEm() {
        return totalWidthFontUnits / (float) unitsPerEm;
    }

    public float advanceEm(ShapedGlyph glyph) {
        return glyph.advanceFontUnits() / (float) unitsPerEm;
    }
}

package com.nana.musicplayer.client.lyric.font;

/** 一个已整形字形及其 HarfBuzz 风格的定位数据，单位为字体单位。 */
public record ShapedGlyph(
        GlyphInfo info,
        int advanceFontUnits,
        int offsetXFontUnits,
        int offsetYFontUnits,
        int clusterIndex) {
}

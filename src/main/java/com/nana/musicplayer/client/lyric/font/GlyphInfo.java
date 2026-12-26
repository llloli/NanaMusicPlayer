package com.nana.musicplayer.client.lyric.font;

import net.minecraft.resources.ResourceLocation;

/**
 * 字形图集中的单个字形。
 *
 * <p>所有 em 空间的值都以字体单位除以 {@code unitsPerEm}；渲染器会把它们乘以请求的
 * 像素大小。{@code widthEm}/{@code heightEm} 描述的是图集四边形（包含图集 padding/margin），
 * 不是字形的 advance。</p>
 */
public record GlyphInfo(
        int glyphId,
        ResourceLocation page,
        float u0, float v0, float u1, float v1,
        float widthEm, float heightEm, float marginEm,
        float bboxXMinEm, float bboxYMinEm, float bboxXMaxEm, float bboxYMaxEm,
        float range,
        int rasterMode) {
}

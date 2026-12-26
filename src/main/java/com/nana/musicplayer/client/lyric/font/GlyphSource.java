package com.nana.musicplayer.client.lyric.font;

/**
 * 字体无关的字形/布局来源。
 *
 * <p>实现必须可以在渲染线程安全调用。Caxton 只是其中一种实现；核心歌词渲染器
 * 不得引用 Caxton 类型。</p>
 */
public interface GlyphSource {

    String fontId();

    int unitsPerEm();

    /**
     * 字形 em 相对 Minecraft 行高的缩放。Caxton 字体 em 通常高于 9px 行高，
     * 因此沿用 0.84；vanilla 字形本身按 9px 行高栅格化，使用 1.0。
     */
    default float glyphSizeRatio() {
        return 0.84f;
    }

    boolean supports(int codePoint);

    /** 对整串文本进行整形，并返回视觉顺序的字形。 */
    ShapedLine shape(String text);

    /**
     * 底层字体/图集仍有效时返回 true。资源重载会替换或关闭字体来源；
     * 渲染器会检查该状态，并在下一帧重建字形来源。
     */
    default boolean isValid() {
        return true;
    }
}

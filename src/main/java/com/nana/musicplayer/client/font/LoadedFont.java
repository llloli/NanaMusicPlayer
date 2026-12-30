package com.nana.musicplayer.client.font;

import com.nana.musicplayer.client.lyric.font.GlyphSource;
import net.minecraft.client.gui.Font;

/**
 * 一次已加载的字体资源，可能同时供界面和歌词使用。
 */
public interface LoadedFont extends AutoCloseable {

    /** 供 Lumina 界面渲染使用的 Minecraft 字体。 */
    Font uiFont();

    /** 供歌词渲染使用的字形来源。 */
    GlyphSource lyricGlyphSource();

    @Override
    void close();
}

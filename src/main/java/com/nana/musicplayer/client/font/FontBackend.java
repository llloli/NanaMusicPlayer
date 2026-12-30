package com.nana.musicplayer.client.font;

import java.nio.file.Path;

/**
 * 字体加载后端。目前只有 Caxton 实现，并且只在 Caxton 已安装时通过反射加载。
 */
public interface FontBackend {

    LoadedFont load(Path fontFile, String displayName) throws Exception;
}

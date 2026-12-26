package com.nana.musicplayer.client.ui;

import java.util.HashMap;
import java.util.Map;

/**
 * 在多次打开窗口之间保留的内存 UI 状态（不写入磁盘）。
 *
 * <p>保存用户最后打开的歌单、其滚动位置，以及本次会话中访问过的每个歌单的滚动位置。
 * 离开世界时清空；磁盘缓存（封面 / 元数据 / 音频）不受影响。</p>
 */
public final class UiMemory {
    private UiMemory() {
    }

    /** 最后打开的歌单（重新打开播放器窗口时恢复）。 */
    static String lastPlaylistId;
    static String lastPlaylistName;

    /** 每个歌单 id 对应的滚动偏移。 */
    static final Map<String, Float> scrollPositions = new HashMap<>();

    /** 清空临时记忆（记住的歌单与滚动偏移）。 */
    public static void clear() {
        lastPlaylistId = null;
        lastPlaylistName = null;
        scrollPositions.clear();
    }
}

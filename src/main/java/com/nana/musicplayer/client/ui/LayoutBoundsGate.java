package com.nana.musicplayer.client.ui;

/** Lumina 布局边界显示（U 键切换）的客户端总开关，默认关闭。 */
public final class LayoutBoundsGate {
    private static volatile boolean enabled;

    private LayoutBoundsGate() {
    }

    public static boolean enabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            var root = PlayerWindow.uiRoot();
            if (root != null) {
                root.layoutBounds(false);
            }
        }
    }
}

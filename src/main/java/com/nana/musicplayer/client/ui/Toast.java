package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.anim.Easing;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.reactive.Signal;
import io.github.ssbaxys.lumina.style.Styles;

/**
 * 底部居中的 Toast：显示消息约两秒，然后淡出隐藏。
 */
final class Toast {
    private static final Signal<Boolean> VISIBLE = Signal.of(false);
    private static boolean closing;
    private static long until;

    private Toast() {
    }

    static Signal<Boolean> visible() {
        return VISIBLE;
    }

    /** 立即隐藏（重建后的 UI 树不带 Toast）。 */
    static void reset() {
        VISIBLE.set(false);
        closing = false;
        until = 0L;
    }

    static void show(String message) {
        PlayerWindow.setText("toast-message", message);
        VISIBLE.set(true);
        closing = false;
        until = System.currentTimeMillis() + 2000L;
        UiElement toast = PlayerWindow.find("toast-message");
        if (toast != null) {
            toast.stopAnimations();
            toast.animate(Styles.OPACITY).from(0f).to(1f).duration(0.16f)
                    .ease(Easing.OUT_CUBIC).play();
            toast.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.16f)
                    .ease(Easing.OUT_BACK).play();
        }
    }

    /** 每帧调用：保持 Toast 居中，并在时间到后关闭。 */
    static void tick() {
        if (!VISIBLE.peek()) {
            return;
        }
        if (System.currentTimeMillis() > until) {
            close();
        } else {
            place();
        }
    }

    /** 将 Toast 水平居中并固定在靠近底边的位置。 */
    private static void place() {
        UiElement toast = PlayerWindow.find("toast-message");
        if (toast == null || toast.parent() == null) {
            return;
        }
        UiElement parent = toast.parent();
        float width = toast.width() > 0f ? toast.width() : 140f;
        float height = toast.height() > 0f ? toast.height() : 24f;
        float left = (parent.width() - width) / 2f;
        float top = parent.height() - height - 50f;
        var params = toast.layoutParams();
        if (Math.abs(params.left - left) < 0.5f && Math.abs(params.top - top) < 0.5f) {
            return;
        }
        params.absolute = true;
        params.right = Float.NaN;
        params.bottom = Float.NaN;
        params.left = left;
        params.top = top;
        toast.invalidateLayout();
    }

    /** 淡出 Toast，然后隐藏。 */
    private static void close() {
        if (closing) {
            return;
        }
        UiElement toast = PlayerWindow.find("toast-message");
        if (toast == null) {
            VISIBLE.set(false);
            return;
        }
        closing = true;
        toast.stopAnimations();
        toast.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f)
                .ease(Easing.IN_CUBIC).play();
        toast.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f)
                .ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    VISIBLE.set(false);
                    closing = false;
                    toast.stopAnimations();
                    toast.clearAnimatedStyle(Styles.OPACITY);
                    toast.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }
}

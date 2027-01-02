package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.anim.AnimatedFloat;
import io.github.ssbaxys.lumina.anim.Spring;
import io.github.ssbaxys.lumina.event.PointerEvent;
import io.github.ssbaxys.lumina.event.UiEvent;
import io.github.ssbaxys.lumina.input.Keys;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.reactive.Signal;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.ColorStops;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.style.State;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.Widget;

/**
 * 播放进度条：一条圆角轨道，鼠标悬停时轨道加粗（连续弹簧动画），移出还原。
 * 不绘制圆点（拖动点），已播进度直接以加粗的轨道填充表示。
 *
 * <p>拖拽逻辑与原来的 Slider 一致：按下/拖动只更新 {@code POSITION}，松手才由
 * {@link PlayerWindow#onSeekReleased()} 提交真正的 seek。</p>
 */
final class SeekBar extends Widget<SeekBar> {
    private static final float TRACK = 3f;
    private static final float TRACK_HOVER = 5f;
    /** 尾端渐变固定使用 48 个界面像素，不随已播长度变长。 */
    private static final float TAIL_GRADIENT_WIDTH = 48f;

    private final Signal<Float> value;
    private AnimatedFloat trackHeight;
    private boolean dragging;
    /** 按下时的鼠标 x 与进度：拖动按位移相对移动，不再跳到点击位置。 */
    private float dragStartX;
    private float dragStartFraction;
    /** 本次按下是否真的拖动过；单纯点击进度条不 seek。 */
    private boolean dragMoved;

    /** @param value 播放进度（0..1） */
    SeekBar(Signal<Float> value) {
        super("seek-bar");
        this.value = value;
        setFocusable(true);
        layoutParams().height = Dim.px(14);
    }

    @Override
    protected void onAttach() {
        trackHeight = new AnimatedFloat(root().animator(), TRACK).spring(Spring.SNAPPY);
        onStateChanged();
    }

    @Override
    protected void onStateChanged() {
        if (trackHeight != null) {
            trackHeight.animateTo(dragging || hasState(State.HOVERED) ? TRACK_HOVER : TRACK);
        }
    }

    private float fraction() {
        Float v = value.peek();
        return v == null ? 0f : Math.max(0f, Math.min(1f, v));
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    @Override
    protected void handleEvent(UiEvent event) {
        if (event.type() == PointerEvent.PRESS
                && ((PointerEvent) event).button() == Keys.MOUSE_LEFT) {
            dragging = true;
            // 按下不跳转：记录起点坐标与当前进度，之后左右拖动从当前进度开始相对移动。
            dragStartX = ((PointerEvent) event).localX();
            dragStartFraction = fraction();
            // 点击（不拖动）不改变进度：只有真正开始拖动时才进入 seek 挂起状态。
            dragMoved = false;
            onStateChanged();
            event.consume();
        } else if (event.type() == PointerEvent.DRAG && dragging) {
            if (!dragMoved) {
                dragMoved = true;
                PlayerWindow.beginSeekDrag();
            }
            float delta = (((PointerEvent) event).localX() - dragStartX) / Math.max(width(), 1f);
            float t = clamp01(dragStartFraction + delta);
            value.set(t);
            PlayerWindow.onSeek();
            event.consume();
        } else if (event.type() == PointerEvent.RELEASE) {
            dragging = false;
            onStateChanged();
            // 只在拖动过之后提交；单纯点击进度条不 seek。
            if (dragMoved) {
                PlayerWindow.onSeekReleased();
            }
        }
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        float t = fraction();
        int accent = style.get(Styles.ACCENT_COLOR);
        float th = trackHeight != null ? trackHeight.get() : TRACK;
        float w = width();
        float cy = height() / 2f;
        Radii track = Radii.all(th / 2f);
        // 底槽 + 已播进度，圆角轨道占满整条宽度。
        canvas.fillRoundRect(0f, cy - th / 2f, w, th, track, Brush.solid(0x20808080));
        // 进度 0 时先显示起点圆点（直径 th），之后从圆点右缘直接按进度增长，
        // 不再等真实进度走满 th 才动；t=1 时正好铺满整条轨道（终点对准）。
        float span = Math.max(0f, w - th);
        float fillW = Math.min(w, th + span * t);
        // 左段保持当前呼吸色，右端固定宽度渐变为背景图主色并提亮 50%；
        // 没有背景图时 BackgroundManager 返回白色。进度不足一个渐变宽度时，
        // 渐变压缩到整个已播部分，避免出现空白。
        int tail = BackgroundManager.progressTailColor();
        float tailStart = fillW > 0f
                ? Math.max(0f, 1f - TAIL_GRADIENT_WIDTH / fillW)
                : 0f;
        Brush fill = tail == accent
                ? Brush.solid(accent)
                : Brush.linear(90f, ColorStops.of(
                        new float[]{0f, tailStart, 1f},
                        new int[]{accent, accent, tail}));
        canvas.fillRoundRect(0f, cy - th / 2f, fillW, th, track, fill);
    }
}

package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.Lumina;
import io.github.ssbaxys.lumina.event.PointerEvent;
import io.github.ssbaxys.lumina.event.UiEvent;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.TextMetrics;
import io.github.ssbaxys.lumina.widget.Widget;

/**
 * 消息通知图标上的未读红点气泡。
 *
 * <p>设计为覆盖整个主窗口的交互层，但只有鼠标落在气泡上时才会拦截事件，其他区域
 * 正常穿透。按住气泡拖动时会留下一个逐渐缩小的原点，气泡与原点之间沿直线放置连续
 * 圆形形成中段收细的黏连“糖丝”；松手后若超过阈值则清除未读，否则回弹到原位。</p>
 */
final class MessageBadge extends Widget<MessageBadge> {
    private static final int BADGE_RED = 0xFFF04438;
    private static final Brush BADGE_BRUSH = Brush.solid(BADGE_RED);
    private static final float COUNT_FONT = 0.4f;
    private static final float MIN_RADIUS = 2.5f;
    private static final float RADIUS_PADDING = 1.0f;
    /** 拖动超过这个距离后原点消失，松手会清除未读。 */
    private static final float DISMISS_DISTANCE = 30.0f;
    private static final float ORIGIN_RATIO = 0.72f;

    private int count;
    private float anchorX;
    private float anchorY;
    private float headX;
    private float headY;
    private float originX;
    private float originY;
    private float pressX;
    private float pressY;
    private float grabX;
    private float grabY;
    private boolean dragging;
    private boolean returning;
    private boolean movedSincePress;
    private long lastNanos;

    MessageBadge() {
        super("message-badge");
        setHitTestable(true);
        setOverflowsBounds(true);
    }

    /** 由主窗口每帧同步图标位置，重新布局或缩放后也能跟随。 */
    void setAnchor(float x, float y) {
        anchorX = x;
        anchorY = y;
        if (!dragging && !returning) {
            headX = x;
            headY = y;
            originX = x;
            originY = y;
        }
    }

    /** 更新未读数量；归零时同时结束未完成的拖拽 / 回弹状态。 */
    void setCount(int value) {
        int next = Math.max(0, value);
        if (next == count) {
            return;
        }
        count = next;
        if (count == 0) {
            if (dragging) {
                PlayerWindow.setMessageBadgeDragging(false);
            }
            resetInteraction();
        }
    }

    private void resetInteraction() {
        dragging = false;
        returning = false;
        movedSincePress = false;
        headX = anchorX;
        headY = anchorY;
        originX = anchorX;
        originY = anchorY;
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        if (count <= 0) {
            return;
        }
        long now = System.nanoTime();
        float dt = lastNanos == 0L ? 0f
                : Math.min(0.05f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;
        if (returning) {
            updateReturn(dt);
        }
        float headRadius = headRadius();
        if (dragging || returning || distance(headX, headY, originX, originY) > 0.05f) {
            drawAdhesion(canvas, headRadius);
        }
        canvas.fillCircle(headX, headY, headRadius, BADGE_BRUSH);
        drawCount(canvas);
    }

    private void updateReturn(float dt) {
        if (dt <= 0f) {
            return;
        }
        float k = 1f - (float) Math.exp(-18f * dt);
        headX += (anchorX - headX) * k;
        headY += (anchorY - headY) * k;
        if (Math.abs(anchorX - headX) < 0.05f && Math.abs(anchorY - headY) < 0.05f) {
            headX = anchorX;
            headY = anchorY;
            originX = anchorX;
            originY = anchorY;
            returning = false;
        }
    }

    /**
     * 画原点、直线黏连桥和收细的脖子。
     *
     * <p>桥沿原点到气泡中心的直线放置一串圆，半径在中点收窄给“拉丝”的黏滞感。
     * 原点半径随距离增大逐步归零，桥在原点接近消失时淡出。</p>
     */
    private void drawAdhesion(Canvas canvas, float headRadius) {
        float dx = headX - originX;
        float dy = headY - originY;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);
        if (dist <= 0.05f) {
            return;
        }
        float ratio = Math.min(1f, dist / DISMISS_DISTANCE);
        float fade = 1f - smoothstep(0.82f, 0.98f, ratio);
        float originRadius = headRadius * ORIGIN_RATIO
                * (float) Math.pow(1f - ratio, 1.15f);
        if (originRadius > 0.35f) {
            canvas.fillCircle(originX, originY, originRadius, BADGE_BRUSH);
        }
        if (originRadius <= 0.35f || fade <= 0.01f) {
            return;
        }
        int steps = 32;
        for (int i = 1; i < steps; i++) {
            float u = i / (float) steps;
            float x = originX + dx * u;
            float y = originY + dy * u;
            float neck = 1f - 0.58f
                    * (float) Math.pow(Math.sin(Math.PI * u), 0.8);
            float base = originRadius + (headRadius - originRadius) * u;
            float radius = base * neck * fade;
            if (radius > 0.25f) {
                canvas.fillCircle(x, y, radius, BADGE_BRUSH);
            }
        }
    }

    private void drawCount(Canvas canvas) {
        String label = label();
        TextMetrics metrics = Lumina.platform().textMetrics();
        float textWidth = metrics.width(label) * COUNT_FONT;
        float textHeight = metrics.lineHeight() * COUNT_FONT;
        canvas.save();
        canvas.translate(headX - textWidth / 2f, headY - textHeight / 2f);
        canvas.scale(COUNT_FONT, COUNT_FONT);
        canvas.drawText(label, 0f, 0f, 0xFFFFFFFF, false);
        canvas.restore();
    }

    private String label() {
        return count > 99 ? "99+" : Integer.toString(count);
    }

    private float headRadius() {
        if (count <= 0) {
            return MIN_RADIUS;
        }
        TextMetrics metrics = Lumina.platform().textMetrics();
        float width = metrics.width(label()) * COUNT_FONT;
        return Math.max(MIN_RADIUS, width / 2f + RADIUS_PADDING);
    }

    @Override
    public UiElement hitTest(float px, float py) {
        if (!isVisible()) {
            return null;
        }
        float localX = px - x();
        float localY = py - y();
        float radius = headRadius() + 1.5f;
        if (Math.abs(localX - headX) > radius || Math.abs(localY - headY) > radius) {
            return null;
        }
        return distance(localX, localY, headX, headY) <= radius ? this : null;
    }

    @Override
    protected void handleEvent(UiEvent event) {
        if (!(event instanceof PointerEvent pointer)) {
            return;
        }
        if (event.type() == PointerEvent.PRESS) {
            if (pointer.button() != 0 || count <= 0) {
                return;
            }
            dragging = true;
            returning = false;
            movedSincePress = false;
            pressX = pointer.localX();
            pressY = pointer.localY();
            grabX = headX - pressX;
            grabY = headY - pressY;
            originX = anchorX;
            originY = anchorY;
            lastNanos = System.nanoTime();
            // 拖拽期间隐藏通知悬浮提示，避免提示跟随手指移动。
            PlayerWindow.setMessageBadgeDragging(true);
            event.consume();
        } else if (event.type() == PointerEvent.DRAG) {
            if (!dragging) {
                return;
            }
            float pointerX = pointer.localX();
            float pointerY = pointer.localY();
            if (distance(pointerX, pointerY, pressX, pressY) > 2.5f) {
                movedSincePress = true;
            }
            headX = pointerX + grabX;
            headY = pointerY + grabY;
            event.consume();
        } else if (event.type() == PointerEvent.RELEASE) {
            if (!dragging) {
                return;
            }
            dragging = false;
            PlayerWindow.setMessageBadgeDragging(false);
            if (!movedSincePress) {
                resetInteraction();
                PlayerWindow.openMessages();
                count = 0;
                setVisible(false);
            } else if (distance(headX, headY, originX, originY) >= DISMISS_DISTANCE) {
                MessageCenter.markRead();
                count = 0;
                resetInteraction();
                setVisible(false);
            } else {
                returning = true;
                lastNanos = System.nanoTime();
            }
            event.consume();
        }
    }

    private static float smoothstep(float edge0, float edge1, float value) {
        float t = Math.max(0f, Math.min(1f, (value - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }

    private static float distance(float x0, float y0, float x1, float y1) {
        float dx = x1 - x0;
        float dy = y1 - y0;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}

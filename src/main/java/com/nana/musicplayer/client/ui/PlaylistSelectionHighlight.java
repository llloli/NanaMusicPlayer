package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.anim.AnimatedFloat;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.anim.Animation;
import io.github.ssbaxys.lumina.anim.Spring;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.widget.VirtualList;
import io.github.ssbaxys.lumina.widget.Widget;

/**
 * 歌单列表的毛玻璃选中条。它浮在行上方，并弹性滑到选中的行而不是直接跳过去，
 * 效果类似设置页签指示器。
 */
final class PlaylistSelectionHighlight extends Widget<PlaylistSelectionHighlight> implements Animation {
    private static final float CORNER = 6f;
    private static final float BLUR = 4f;

    private final VirtualList<?> list;
    private AnimatedFloat y;
    private float targetY;
    private float targetX;
    private int index = -1;
    private int lastIndex = -1;
    private float lastScroll = Float.NaN;
    private boolean initialised;

    PlaylistSelectionHighlight(VirtualList<?> list) {
        super("playlist-selection-highlight");
        this.list = list;
        setHitTestable(false);
    }

    void index(int value) {
        index = value;
    }

    @Override
    protected void onAttach() {
        if (root() != null) {
            root().animator().start(this);
        }
    }

    @Override
    public boolean tick(float dt) {
        if (root() == null) {
            return true;
        }
        if (y == null) {
            y = new AnimatedFloat(root().animator(), 0f).spring(Spring.SNAPPY);
            root().animator().start(this);
        }
        if (index < 0) {
            return true;
        }
        UiElement parent = parent();
        if (parent == null) {
            return true;
        }
        // 位置相对宿主计算：列表自身可能还在宿主内偏移。
        float baseX = list.screenX() - parent.screenX();
        float baseY = list.screenY() - parent.screenY();
        targetX = baseX + list.padding().left();
        targetY = baseY + list.padding().top() + index * list.rowHeight() - list.scrollOffset();
        float scroll = list.scrollOffset();
        if (!initialised) {
            y.snapTo(targetY);
            initialised = true;
            lastIndex = index;
        } else if (index != lastIndex) {
            // 选中项变化：用弹性动画滑动过去。
            lastIndex = index;
            y.animateTo(targetY);
        } else if (Float.isNaN(lastScroll) || Math.abs(scroll - lastScroll) > 0.01f) {
            // 列表滚动：精确跟随该行，而不是滞后。
            y.snapTo(targetY);
        }
        // 没有滚动也没有选中变化：让弹性动画自然结束。
        lastScroll = scroll;
        return true;
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        if (y == null || index < 0) {
            return;
        }
        float rowHeight = list.rowHeight();
        // 与行宽一致：VirtualList 现在始终为滚动条预留槽位。
        float width = list.width() - list.padding().horizontal() - 6f;   // BAR_WIDTH (4) + 2
        float top = y.get();
        // 与 VirtualList 的内容裁剪区保持一致：封面等行内容会在列表内容区边界消失，
        // 高亮条不能继续显示到宿主/滚动条预留区，否则两者会在滚动到列表边缘时错位。
        float clipX = list.screenX() - screenX() + list.padding().left();
        float clipY = list.screenY() - screenY() + list.padding().top();
        float clipW = Math.max(0f, list.width() - list.padding().horizontal());
        float clipH = Math.max(0f, list.height() - list.padding().vertical());
        canvas.save();
        canvas.clipRect(clipX, clipY, clipW, clipH);
        canvas.drawBackdropBlur(targetX, top, width, rowHeight, Radii.all(CORNER), BLUR);
        canvas.fillRoundRect(targetX, top, width, rowHeight, Radii.all(CORNER),
                Brush.solid(0x09000000));
        GlassStyle.rim(canvas, targetX, top, width, rowHeight, Radii.all(CORNER));
        // 选中指示条随高亮带一起移动。
        canvas.fillRoundRect(targetX + 2f, top + (rowHeight - 14f) / 2f, 2f, 14f,
                Radii.all(1f), Brush.solid(PlayerWindow.accentColor()));
        canvas.restore();
    }
}

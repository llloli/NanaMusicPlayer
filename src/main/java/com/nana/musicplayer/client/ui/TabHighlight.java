package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.anim.AnimatedFloat;
import io.github.ssbaxys.lumina.anim.Animation;
import io.github.ssbaxys.lumina.anim.Spring;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.widget.Widget;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

/**
 * 页签行的毛玻璃高亮（发现 / 歌单，以及搜索页的歌单 / 专辑 / 歌手）。
 * 外观和弹性动画与歌单选中带一致，但会跟随当前激活的页签并在页签间滑动。
 */
final class TabHighlight extends Widget<TabHighlight> implements Animation {
    private static final float CORNER = 6f;
    private static final float BLUR = 0f;
    /** 页签文字左右的留白（增大可让高亮带更宽）。 */
    private static final float PAD_X = 4f;
    /** 页签文字上下的留白（增大可让高亮带更高）。 */
    private static final float PAD_Y = 0f;
    /** 高亮带的最小高度，让较矮的标签也能获得舒适的胶囊形状。 */
    private static final float MIN_HEIGHT = 8f;

    private final UiElement host;
    private final List<UiElement> tabs;
    private final IntSupplier selectedIndex;

    private AnimatedFloat x;
    private AnimatedFloat width;
    private float targetX;
    private float targetY;
    private float targetW;
    private float targetH;
    private boolean initialised;
    /** 弹性动画开始前先等待的帧数，避免首次布局时产生动画。 */
    private int settleFrames;

    /** 通用构造：按索引选中 {@code tabs} 里的某一项。 */
    TabHighlight(UiElement host, List<UiElement> tabs, IntSupplier selectedIndex) {
        super("tab-selection-highlight");
        this.host = host;
        this.tabs = tabs;
        this.selectedIndex = selectedIndex;
        setHitTestable(false);
    }

    /** 兼容「发现 / 歌单」两个 tab 的旧用法。 */
    TabHighlight(UiElement host, UiElement discoverTab, UiElement playlistsTab,
                 BooleanSupplier discoverActive) {
        this(host, List.of(discoverTab, playlistsTab),
                () -> discoverActive.getAsBoolean() ? 0 : 1);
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
        if (x == null) {
            x = new AnimatedFloat(root().animator(), 0f).spring(Spring.SNAPPY);
            width = new AnimatedFloat(root().animator(), 0f).spring(Spring.SNAPPY);
            root().animator().start(this);
        }
        if (tabs.isEmpty()) {
            return true;
        }
        int index = Math.max(0, Math.min(tabs.size() - 1, selectedIndex.getAsInt()));
        UiElement target = tabs.get(index);
        if (target == null) {
            return true;
        }
        // 自身 bounds 从 host 的内容区（padding 之后）开始，所以要先扣掉 host padding，
        // 否则 host 有内边距时高亮带会整体偏移。
        float baseX = target.screenX() - host.screenX() - host.padding().left();
        float baseY = target.screenY() - host.screenY() - host.padding().top();
        targetX = baseX;
        targetY = baseY;
        targetW = target.width();
        targetH = target.height();
        if (!initialised || settleFrames < 3) {
            x.snapTo(targetX);
            width.snapTo(targetW);
            initialised = true;
            settleFrames++;
        } else {
            x.animateTo(targetX);
            width.animateTo(targetW);
        }
        return true;
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        if (x == null || targetH <= 0f) {
            return;
        }
        float h = Math.max(MIN_HEIGHT, targetH + PAD_Y * 2f);
        float w = width.get() + PAD_X * 2f;
        float left = x.get() - PAD_X;
        float top = targetY + (targetH - h) / 2f;
        // 不裁剪：高亮带因内边距而比页签行更高、更宽，按控件边界裁剪会切掉圆角和上下留白。
        canvas.drawBackdropBlur(left, top, w, h, Radii.all(CORNER), BLUR);
        canvas.fillRoundRect(left, top, w, h, Radii.all(CORNER), Brush.solid(0x10000000));
    }
}

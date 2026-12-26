package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.anim.AnimatedFloat;
import io.github.ssbaxys.lumina.anim.Animation;
import io.github.ssbaxys.lumina.anim.Spring;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.Shadow;
import io.github.ssbaxys.lumina.widget.Widget;

import java.util.function.IntSupplier;

/**
 * 左侧功能栏（rail）的选中高亮：一个毛玻璃圆角带，垂直跟随「搜索 / 主页 / 房间」三个按钮，
 * 切换页面时用弹簧动画滑动过去。
 */
final class RailHighlight extends Widget<RailHighlight> implements Animation {
    private static final float CORNER = 6f;
    private static final float BLUR = 2f;
    /** 与 CSS box-shadow: 0px 0px 5px rgba(0, 0, 0, 0.05) 对应。 */
    private static final Shadow SELECTION_SHADOW =
            new Shadow(0f, 0f, 5f, 0f, 0x0D000000);

    private final UiElement host;
    private final UiElement searchBtn;
    private final UiElement mainBtn;
    private final UiElement roomBtn;
    private final IntSupplier selectedIndex;

    private AnimatedFloat y;
    private float targetY;
    private float targetH;
    private float targetW;
    private boolean initialised;
    private int settleFrames;

    RailHighlight(UiElement host, UiElement searchBtn, UiElement mainBtn,
                  UiElement roomBtn, IntSupplier selectedIndex) {
        super("rail-selection-highlight");
        this.host = host;
        this.searchBtn = searchBtn;
        this.mainBtn = mainBtn;
        this.roomBtn = roomBtn;
        this.selectedIndex = selectedIndex;
        setHitTestable(false);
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
        UiElement target = switch (selectedIndex.getAsInt()) {
            case 0 -> searchBtn;
            case 1 -> mainBtn;
            default -> roomBtn;
        };
        if (target == null) {
            return true;
        }
        // 首次布局前按钮的宽高还是 0，此时 screenY() 也没有意义；
        // 等布局完成再初始化，避免第一帧把高亮 snap 到错误位置。
        if (target.width() <= 0f || target.height() <= 0f) {
            return true;
        }
        targetY = target.screenY() - host.screenY() - host.padding().top();
        targetH = target.height();
        targetW = target.width();
        if (!initialised || settleFrames < 3) {
            y.snapTo(targetY);
            initialised = true;
            settleFrames++;
        } else {
            y.animateTo(targetY);
        }
        return true;
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        if (y == null || targetH <= 0f || targetW <= 0f) {
            return;
        }
        // 高亮带与按钮同尺寸（16px），水平居中于 rail 内容区。
        float w = targetW;
        float h = targetH;
        float left = (width() - w) / 2f;
        float top = y.get();
        // 选中高亮是自绘 Widget，阴影也要按当前滑动位置单独绘制；使用 outer shadow 避免
        // 透过半透明高亮带显示，保持与 CSS box-shadow 一致。
        canvas.drawOuterShadow(left, top, w, h, Radii.all(CORNER), SELECTION_SHADOW);
        canvas.drawBackdropBlur(left, top, w, h, Radii.all(CORNER), BLUR);
        canvas.fillRoundRect(left, top, w, h, Radii.all(CORNER), Brush.solid(0x09FFFFFF));
        GlassStyle.rim(canvas, left, top, w, h, Radii.all(CORNER));
    }
}

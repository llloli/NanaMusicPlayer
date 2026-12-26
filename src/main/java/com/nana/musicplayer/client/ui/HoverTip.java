package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.geom.Insets;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.node.UiRoot;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.Shadow;
import io.github.ssbaxys.lumina.style.Style;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.Tooltip;
import io.github.ssbaxys.lumina.widget.Tooltips;

import java.util.function.Consumer;

/**
 * 共用的悬停提示工具：整个模组使用同一套毛玻璃外观（半透明填充 + 折射边缘），
 * 并集中在一处调整样式。
 *
 * <pre>{@code
 * HoverTip.install(find("settings-open"), "设置");
 * HoverTip.style(uiRoot, b -> b.set(Styles.BACKGROUND, Brush.solid(0xFFFDFDFD)));
 * }</pre>
 */
public final class HoverTip {
    private static final String STYLE_CLASS = "tooltip";

    private HoverTip() {
    }

    /** 给 {@code target} 挂上提示框。 */
    public static Tooltip install(UiElement target, String text) {
        Tooltip tip = Tooltips.attach(target, text == null ? "" : text);
        return styleTip(tip);
    }

    /** 同上，并指定提示框相对光标的偏移 (dx, dy)，单位为 GUI 像素。 */
    public static Tooltip install(UiElement target, String text, float dx, float dy) {
        Tooltip tip = install(target, text);
        if (tip != null) {
            tip.offset(dx, dy);
        }
        return tip;
    }

    /** 把公共样式应用到别处创建的提示框。 */
    public static Tooltip styleTip(Tooltip tip) {
        if (tip == null) {
            return null;
        }
        tip.kind(Tooltip.Kind.MODERN).delay(0.35f).follow(true).offset(5f, 5f);
        return tip;
    }

    /** 在 root 的主题上安装默认现代样式（构建完成后调用一次）。 */
    public static void applyStyle(UiRoot root) {
        if (root == null || root.theme() == null) {
            return;
        }
        root.theme().edit(STYLE_CLASS, HoverTip::defaults);
    }

    /** 运行时改样式：以默认值为基础叠加给定覆盖项，作用于该 root 上的所有提示框。 */
    public static void style(UiRoot root, Consumer<Style.Builder> overrides) {
        if (root == null || root.theme() == null) {
            return;
        }
        root.theme().edit(STYLE_CLASS, builder -> {
            defaults(builder);
            if (overrides != null) {
                overrides.accept(builder);
            }
        });
    }

    private static void defaults(Style.Builder builder) {
        builder.set(Styles.BACKGROUND, Brush.solid(0x4DFFFFFF))
                // 主题的 tooltip 默认样式自带 1px 实线边框；改用 glass-rim 后必须把它清掉，
                // 否则旧边框会和玻璃边缘叠加成一条灰边。
                .set(Styles.BORDER_WIDTH, 0f)
                // 毛玻璃效果：提示框后方的画面会被模糊。
                .set(Styles.BACKDROP_BLUR, 1f)
                .set(Styles.GLASS_RIM, 0.8f)
                .set(Styles.RADIUS, Radii.all(6f))
                .set(Styles.PADDING, Insets.of(4, 4))
                .set(Styles.TEXT_COLOR, 0xFF3A3A3A)
                .set(Styles.TEXT_SHADOW, false)
                .set(Styles.SHADOW, new Shadow(0, 0, 5, 0, 0x14000000));
    }
}

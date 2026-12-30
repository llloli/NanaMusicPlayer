package io.github.ssbaxys.lumina.neoforge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;

/**
 * 可选的 Lumina UI 字体覆盖。
 *
 * <p>默认返回当前 Minecraft 字体，从而自动跟随原版字体和资源包字体。</p>
 */
public final class LuminaFonts {
    private static volatile Font override;

    private LuminaFonts() {
    }

    /** 将后续 Lumina 文本渲染切换为指定字体；传入 null 恢复跟随 Minecraft 字体。 */
    public static void set(Font font) {
        override = font;
    }

    /** 恢复跟随 Minecraft 当前字体。 */
    public static void clear() {
        override = null;
    }

    /** 当前使用的 UI 字体。 */
    public static Font current() {
        Font font = override;
        return font != null ? font : Minecraft.getInstance().font;
    }

    public static boolean isOverridden() {
        return override != null;
    }
}

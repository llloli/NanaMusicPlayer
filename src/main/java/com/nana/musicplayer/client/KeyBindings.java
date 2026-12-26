package com.nana.musicplayer.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/**
 * 音乐播放器界面的按键绑定。
 */
public final class KeyBindings {
    public static final String CATEGORY = "key.categories.nanamusicplayer";

    /** 打开 Lumina UI 主窗口。 */
    public static final KeyMapping OPEN_LUMINA = new KeyMapping(
            "key.nanamusicplayer.open_lumina",
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_F9,
            CATEGORY
    );

    /** 按键捕获等待期间为 true（由设置窗口触发）。 */
    public static boolean capturing;

    /** Lumina 窗口快捷键的本地化显示文本。 */
    public static String openLuminaKeyText() {
        return OPEN_LUMINA.getTranslatedKeyMessage().getString();
    }

    /** 开始捕获下一次按下的键，作为 Lumina 窗口快捷键。 */
    public static void startCaptureLumina() {
        capturing = true;
    }

    /** 给定的 GLFW 按键码是否为当前正在编辑的绑定。 */
    public static boolean isCurrentKey(int keyCode) {
        return OPEN_LUMINA.getKey().getValue() == keyCode;
    }

    /** 将捕获的按键应用到绑定并写入 options.txt。 */
    public static void applyCapturedKey(InputConstants.Key key) {
        OPEN_LUMINA.setKey(key);
        KeyMapping.resetMapping();
        capturing = false;
        // 不保存的话改动只存在于内存中，options.txt 仍保留旧按键。
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft != null && minecraft.options != null) {
            minecraft.options.save();
        }
    }

    private KeyBindings() {
    }
}

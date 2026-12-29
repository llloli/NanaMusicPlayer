package com.nana.musicplayer.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.nana.musicplayer.config.MusicPlayerConfig;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/**
 * 音乐播放器界面的按键绑定与快捷键。
 *
 * <p>打开界面的快捷键沿用 Minecraft 的 {@link KeyMapping}，可在原版控制页修改；
 * 上一曲 / 下一曲需要「修饰键 + 最终按键」组合，原版 KeyMapping 不支持修饰键，
 * 因此单独保存在模组配置中，并在设置页的键位页捕获和显示。</p>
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

    /** 正在等待捕获的快捷键目标。 */
    public enum CaptureTarget {
        NONE, OPEN_LUMINA, PREVIOUS_SONG, NEXT_SONG
    }

    /** 所有 GLFW 修饰键，用于匹配时严格比较，防止额外按下 Shift 仍误触发。 */
    private static final int ALL_MODIFIER_MASK = GLFW.GLFW_MOD_SHIFT
            | GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_ALT | GLFW.GLFW_MOD_SUPER;
    /** 允许作为组合键修饰键的集合：Shift 不再作为修饰键。 */
    private static final int ALLOWED_MODIFIER_MASK = GLFW.GLFW_MOD_CONTROL
            | GLFW.GLFW_MOD_ALT | GLFW.GLFW_MOD_SUPER;
    private static final int DEFAULT_PREV_MODIFIERS = GLFW.GLFW_MOD_ALT;
    private static final int DEFAULT_PREV_KEY = GLFW.GLFW_KEY_LEFT;
    private static final int DEFAULT_NEXT_MODIFIERS = GLFW.GLFW_MOD_ALT;
    private static final int DEFAULT_NEXT_KEY = GLFW.GLFW_KEY_RIGHT;

    /** 按键捕获等待期间为 true（由设置窗口触发）。 */
    public static boolean capturing;
    private static CaptureTarget captureTarget = CaptureTarget.NONE;

    /** Lumina 窗口快捷键的显示文本；键盘按键统一使用字符 / 英文名。 */
    public static String openLuminaKeyText() {
        InputConstants.Key key = OPEN_LUMINA.getKey();
        if (key.getType() == InputConstants.Type.KEYSYM) {
            return keyText(key.getValue());
        }
        return OPEN_LUMINA.getTranslatedKeyMessage().getString();
    }

    /** 开始捕获下一次按下的键，作为 Lumina 窗口快捷键。 */
    public static void startCaptureLumina() {
        beginCapture(CaptureTarget.OPEN_LUMINA);
    }

    /** 开始捕获「修饰键 + 按键」作为上一曲快捷键。 */
    public static void startCapturePreviousSong() {
        beginCapture(CaptureTarget.PREVIOUS_SONG);
    }

    /** 开始捕获「修饰键 + 按键」作为下一曲快捷键。 */
    public static void startCaptureNextSong() {
        beginCapture(CaptureTarget.NEXT_SONG);
    }

    private static void beginCapture(CaptureTarget target) {
        captureTarget = target;
        capturing = target != CaptureTarget.NONE;
    }

    /** 取消正在进行的按键捕获。 */
    public static void cancelCapture() {
        capturing = false;
        captureTarget = CaptureTarget.NONE;
    }

    public static CaptureTarget captureTarget() {
        return captureTarget;
    }

    /** 给定的 GLFW 按键码是否为当前正在编辑的打开快捷键。 */
    public static boolean isCurrentKey(int keyCode) {
        return OPEN_LUMINA.getKey().getValue() == keyCode;
    }

    /** 将捕获的按键应用到打开快捷键并写入 options.txt。 */
    public static void applyCapturedKey(InputConstants.Key key) {
        if (captureTarget != CaptureTarget.OPEN_LUMINA) {
            return;
        }
        OPEN_LUMINA.setKey(key);
        KeyMapping.resetMapping();
        cancelCapture();
        // 不保存的话改动只存在于内存中，options.txt 仍保留旧按键。
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft != null && minecraft.options != null) {
            minecraft.options.save();
        }
    }

    /**
     * 应用捕获到的上一曲 / 下一曲组合键。
     *
     * <p>修饰键只能是 Ctrl / Alt / Super，Shift 不再支持；最终按键不能是修饰键，
     * 也不能是 Backspace / 空格 / Enter。不满足时不修改绑定并返回 false，由界面提示用户继续捕获。</p>
     */
    public static boolean applyCapturedCombo(int modifiers, int keyCode) {
        if (captureTarget != CaptureTarget.PREVIOUS_SONG
                && captureTarget != CaptureTarget.NEXT_SONG) {
            return false;
        }
        int allMods = modifiers & ALL_MODIFIER_MASK;
        int mods = allMods & ALLOWED_MODIFIER_MASK;
        // Shift 不能再作为修饰键；Backspace、空格、Enter 不能作为最终按键。
        if ((allMods & GLFW.GLFW_MOD_SHIFT) != 0 || mods == 0 || keyCode <= 0
                || isModifierKey(keyCode) || keyCode == GLFW.GLFW_KEY_ESCAPE
                || isDisallowedFinalKey(keyCode)) {
            return false;
        }
        if (captureTarget == CaptureTarget.PREVIOUS_SONG) {
            MusicPlayerConfig.setPrevSongCombo(mods, keyCode);
        } else {
            MusicPlayerConfig.setNextSongCombo(mods, keyCode);
        }
        cancelCapture();
        return true;
    }

    /** 修饰键本身不能作为组合键的最终按键。 */
    public static boolean isModifierKey(int keyCode) {
        return keyCode == GLFW.GLFW_KEY_LEFT_SHIFT || keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT
                || keyCode == GLFW.GLFW_KEY_LEFT_CONTROL || keyCode == GLFW.GLFW_KEY_RIGHT_CONTROL
                || keyCode == GLFW.GLFW_KEY_LEFT_ALT || keyCode == GLFW.GLFW_KEY_RIGHT_ALT
                || keyCode == GLFW.GLFW_KEY_LEFT_SUPER || keyCode == GLFW.GLFW_KEY_RIGHT_SUPER;
    }

    /** Shift 不再允许作为组合键的修饰键。 */
    public static boolean isDisallowedModifierKey(int keyCode) {
        return keyCode == GLFW.GLFW_KEY_LEFT_SHIFT || keyCode == GLFW.GLFW_KEY_RIGHT_SHIFT;
    }

    /** 不适合作为组合键最终按键的特殊键。 */
    public static boolean isDisallowedFinalKey(int keyCode) {
        return keyCode == GLFW.GLFW_KEY_BACKSPACE || keyCode == GLFW.GLFW_KEY_SPACE
                || keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER;
    }

    public static int prevSongModifiers() {
        return configuredModifiers(MusicPlayerConfig.prevSongModifiers(), DEFAULT_PREV_MODIFIERS);
    }

    public static int prevSongKey() {
        return configuredKey(MusicPlayerConfig.prevSongKey(), DEFAULT_PREV_KEY);
    }

    public static int nextSongModifiers() {
        return configuredModifiers(MusicPlayerConfig.nextSongModifiers(), DEFAULT_NEXT_MODIFIERS);
    }

    public static int nextSongKey() {
        return configuredKey(MusicPlayerConfig.nextSongKey(), DEFAULT_NEXT_KEY);
    }

    /** 上一曲的显示文本，例如 "Alt + ←"。 */
    public static String prevSongComboText() {
        return comboText(prevSongModifiers(), prevSongKey());
    }

    /** 下一曲的显示文本，例如 "Alt + →"。 */
    public static String nextSongComboText() {
        return comboText(nextSongModifiers(), nextSongKey());
    }

    /** 当前按键事件是否匹配上一曲组合键。 */
    public static boolean matchesPrevSong(int keyCode, int modifiers) {
        return keyCode == prevSongKey()
                && (modifiers & ALL_MODIFIER_MASK) == prevSongModifiers();
    }

    /** 当前按键事件是否匹配下一曲组合键。 */
    public static boolean matchesNextSong(int keyCode, int modifiers) {
        return keyCode == nextSongKey()
                && (modifiers & ALL_MODIFIER_MASK) == nextSongModifiers();
    }

    /** 配置文件手工修改后可能出现无修饰键或非法最终按键；此时回退到默认组合键。 */
    private static int configuredModifiers(int raw, int fallback) {
        int value = raw & ALLOWED_MODIFIER_MASK;
        return value == 0 ? fallback : value;
    }

    private static int configuredKey(int raw, int fallback) {
        if (raw <= 0 || raw == GLFW.GLFW_KEY_ESCAPE || isModifierKey(raw)
                || isDisallowedFinalKey(raw)) {
            return fallback;
        }
        return raw;
    }

    private static String comboText(int modifiers, int keyCode) {
        StringBuilder builder = new StringBuilder();
        if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            builder.append("Ctrl + ");
        }
        if ((modifiers & GLFW.GLFW_MOD_ALT) != 0) {
            builder.append("Alt + ");
        }
        if ((modifiers & GLFW.GLFW_MOD_SUPER) != 0) {
            builder.append("Super + ");
        }
        return builder.append(keyText(keyCode)).toString();
    }

    private static String keyText(int keyCode) {
        return switch (keyCode) {
            case GLFW.GLFW_KEY_LEFT -> "←";
            case GLFW.GLFW_KEY_RIGHT -> "→";
            case GLFW.GLFW_KEY_UP -> "↑";
            case GLFW.GLFW_KEY_DOWN -> "↓";
            case GLFW.GLFW_KEY_SPACE -> "Space";
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> "Enter";
            case GLFW.GLFW_KEY_TAB -> "Tab";
            case GLFW.GLFW_KEY_BACKSPACE -> "Backspace";
            case GLFW.GLFW_KEY_ESCAPE -> "Esc";
            case GLFW.GLFW_KEY_INSERT -> "Insert";
            case GLFW.GLFW_KEY_DELETE -> "Delete";
            case GLFW.GLFW_KEY_HOME -> "Home";
            case GLFW.GLFW_KEY_END -> "End";
            case GLFW.GLFW_KEY_PAGE_UP -> "Page Up";
            case GLFW.GLFW_KEY_PAGE_DOWN -> "Page Down";
            case GLFW.GLFW_KEY_CAPS_LOCK -> "Caps Lock";
            case GLFW.GLFW_KEY_NUM_LOCK -> "Num Lock";
            case GLFW.GLFW_KEY_SCROLL_LOCK -> "Scroll Lock";
            case GLFW.GLFW_KEY_PRINT_SCREEN -> "Print Screen";
            case GLFW.GLFW_KEY_PAUSE -> "Pause";
            case GLFW.GLFW_KEY_LEFT_SHIFT -> "Left Shift";
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> "Right Shift";
            case GLFW.GLFW_KEY_LEFT_CONTROL -> "Left Ctrl";
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> "Right Ctrl";
            case GLFW.GLFW_KEY_LEFT_ALT -> "Left Alt";
            case GLFW.GLFW_KEY_RIGHT_ALT -> "Right Alt";
            case GLFW.GLFW_KEY_LEFT_SUPER -> "Left Super";
            case GLFW.GLFW_KEY_RIGHT_SUPER -> "Right Super";
            case GLFW.GLFW_KEY_MINUS -> "-";
            case GLFW.GLFW_KEY_EQUAL -> "=";
            case GLFW.GLFW_KEY_LEFT_BRACKET -> "[";
            case GLFW.GLFW_KEY_RIGHT_BRACKET -> "]";
            case GLFW.GLFW_KEY_BACKSLASH -> "\\";
            case GLFW.GLFW_KEY_SEMICOLON -> ";";
            case GLFW.GLFW_KEY_APOSTROPHE -> "'";
            case GLFW.GLFW_KEY_COMMA -> ",";
            case GLFW.GLFW_KEY_PERIOD -> ".";
            case GLFW.GLFW_KEY_SLASH -> "/";
            case GLFW.GLFW_KEY_GRAVE_ACCENT -> "`";
            default -> {
                try {
                    yield InputConstants.getKey(keyCode, 0).getDisplayName().getString();
                } catch (Exception error) {
                    yield "Key";
                }
            }
        };
    }

    private KeyBindings() {
    }
}

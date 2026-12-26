package com.nana.musicplayer.util;

/**
 * 名称/标题的长度限制按显示宽度计算：中文字符（以及其它非 ASCII 字符）算 1，
 * ASCII 英文字符、数字、空格和半角标点算 0.5。超过上限时按完整 Unicode 字符截断。
 */
public final class TextWidthLimit {
    private TextWidthLimit() {
    }

    public static float units(String text) {
        if (text == null) {
            return 0f;
        }
        float units = 0f;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            units += codePoint <= 0x7F ? 0.5f : 1f;
            i += Character.charCount(codePoint);
        }
        return units;
    }

    /** 返回加权长度不超过 {@code maxUnits} 的最长前缀。 */
    public static String limit(String text, float maxUnits) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        float units = 0f;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            float width = codePoint <= 0x7F ? 0.5f : 1f;
            if (units + width > maxUnits + 0.0001f) {
                break;
            }
            out.appendCodePoint(codePoint);
            units += width;
            i += Character.charCount(codePoint);
        }
        return out.toString();
    }
}

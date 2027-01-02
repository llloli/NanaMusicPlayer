package com.nana.musicplayer.config;

import com.nana.musicplayer.music.LocalCrypto;
import com.nana.musicplayer.music.LoginStore;
import com.nana.musicplayer.util.TextWidthLimit;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Mod 配置，保存在 {@code config/nanamusicplayer-client.toml}。
 *
 * <p>播放器设置保存在这里，重启后仍然有效。该配置规范在
 * {@link com.nana.musicplayer.NanaMusicPlayer} 中注册为 CLIENT 类型。</p>
 */
public final class MusicPlayerConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();
    private static final String DEFAULT_APP_TITLE = "奈の音乐播放器";
    private static final String QQ_UIN_CONTEXT = "config-qq-uin";
    private static volatile String cachedQqUin;

    public static final ModConfigSpec.DoubleValue VOLUME;
    public static final ModConfigSpec.ConfigValue<String> PLAY_MODE;
    public static final ModConfigSpec.BooleanValue LYRICS;
    public static final ModConfigSpec.ConfigValue<String> QUALITY;
    public static final ModConfigSpec.ConfigValue<String> QQ_UIN;
    public static final ModConfigSpec.ConfigValue<String> CACHE_LIMIT;
    public static final ModConfigSpec.DoubleValue LYRIC_GLOW_RADIUS;
    public static final ModConfigSpec.DoubleValue LYRIC_GLOW_STRENGTH;
    public static final ModConfigSpec.DoubleValue LYRIC_OUTLINE_WIDTH;
    public static final ModConfigSpec.DoubleValue LYRIC_OUTLINE_OPACITY;
    public static final ModConfigSpec.DoubleValue LYRIC_INNER_GLOW_WIDTH;
    public static final ModConfigSpec.DoubleValue LYRIC_INNER_GLOW_OPACITY;
    public static final ModConfigSpec.DoubleValue LYRIC_FONT_SCALE;
    public static final ModConfigSpec.DoubleValue LYRIC_UNSUNG_ALPHA;
    public static final ModConfigSpec.DoubleValue LYRIC_CONTEXT_ALPHA;
    public static final ModConfigSpec.ConfigValue<String> LYRIC_POSITION;
    public static final ModConfigSpec.IntValue LYRIC_MAX_CHARS;
    public static final ModConfigSpec.IntValue LYRIC_LINE_GAP;
    public static final ModConfigSpec.DoubleValue LYRIC_TRANSLATION_SCALE;
    public static final ModConfigSpec.DoubleValue LYRIC_TRANSLATION_ALPHA;
    public static final ModConfigSpec.BooleanValue PRELOAD;
    public static final ModConfigSpec.BooleanValue MILLION_PLAYLIST_ENABLED;
    public static final ModConfigSpec.BooleanValue DAILY30_PLAYLIST_ENABLED;
    public static final ModConfigSpec.ConfigValue<String> LYRIC_COLOR;
    public static final ModConfigSpec.BooleanValue LYRIC_FOLLOW_COVER;
    public static final ModConfigSpec.BooleanValue LYRIC_GRADIENT;
    public static final ModConfigSpec.DoubleValue LYRIC_GRADIENT_WIDTH;
    public static final ModConfigSpec.DoubleValue LYRIC_GRADIENT_WIDTH_2;
    public static final ModConfigSpec.ConfigValue<String> LYRIC_PRESET;
    public static final ModConfigSpec.ConfigValue<String> LYRIC_ALIGNMENT;
    public static final ModConfigSpec.DoubleValue LYRIC_OFFSET_X;
    public static final ModConfigSpec.DoubleValue LYRIC_OFFSET_Y;
    public static final ModConfigSpec.IntValue LYRIC_LINES;
    public static final ModConfigSpec.ConfigValue<String> BACKGROUND_IMAGE;
    public static final ModConfigSpec.ConfigValue<String> APP_TITLE;
    public static final ModConfigSpec.ConfigValue<String> UI_ACCENT_COLOR;
    public static final ModConfigSpec.ConfigValue<String> UI_ACCENT_PRESET;
    public static final ModConfigSpec.ConfigValue<String> UI_ACCENT_CUSTOM;
    public static final ModConfigSpec.DoubleValue BACKGROUND_BLUR;
    public static final ModConfigSpec.BooleanValue WEATHER_EFFECTS_ENABLED;
    public static final ModConfigSpec.BooleanValue FOLLOW_GAMEGUI_ZOOM;
    public static final ModConfigSpec.DoubleValue CUSTOM_ZOOM_SCALE;
    public static final ModConfigSpec.ConfigValue<String> IMAGE_PICKER_PATH;
    public static final ModConfigSpec.ConfigValue<String> UI_FONT;
    public static final ModConfigSpec.ConfigValue<String> LYRIC_FONT;
    public static final ModConfigSpec.BooleanValue DEBUG_LOG_ENABLED;
    public static final ModConfigSpec.IntValue PREV_SONG_MODIFIERS;
    public static final ModConfigSpec.IntValue PREV_SONG_KEY;
    public static final ModConfigSpec.IntValue NEXT_SONG_MODIFIERS;
    public static final ModConfigSpec.IntValue NEXT_SONG_KEY;

    static {
        BUILDER.comment("播放控制").push("playback");

        VOLUME = BUILDER
                .comment("播放器音量，0.0（静音）到 1.0（最大）")
                .defineInRange("volume", 1.0d, 0.0d, 1.0d);

        PLAY_MODE = BUILDER
                .comment("播放模式：sequence（顺序）、shuffle（随机）或 repeat_one（单曲循环）")
                .define("playMode", "sequence");

        LYRICS = BUILDER
                .comment("是否启用歌词")
                .define("lyrics", true);

        PRELOAD = BUILDER
                .comment("在当前歌曲结束前提前下载下一首")
                .define("preloadNext", true);

        QUALITY = BUILDER
                .comment("音质：RQ（标准）、HQ（高品质）或 SQ（无损）")
                .define("quality", "RQ");

        BUILDER.pop();

        BUILDER.comment("QQ 音乐账号").push("music");

        QQ_UIN = BUILDER
                .comment("用于加载“我的歌单”的 QQ 号（静态加密保存）")
                .define("qqUin", "");

        BUILDER.pop();

        BUILDER.comment("推荐歌单").push("recommend");

        MILLION_PLAYLIST_ENABLED = BUILDER
                .comment("启用百万收藏歌单")
                .define("millionPlaylistEnabled", true);

        DAILY30_PLAYLIST_ENABLED = BUILDER
                .comment("启用每日30首歌单")
                .define("daily30PlaylistEnabled", true);

        BUILDER.pop();

        BUILDER.comment("屏幕歌词").push("lyric");

        LYRIC_GLOW_RADIUS = BUILDER
                .comment("歌词泛光扩散半径（高斯模糊半径，取值 1–9）")
                .defineInRange("lyricGlowRadius", 3.0d, 1.0d, 9.0d);

        LYRIC_GLOW_STRENGTH = BUILDER
                .comment("歌词泛光不透明度，0.0（不可见）到 1.0（不透明）")
                .defineInRange("lyricGlowStrength", 0.0d, 0.0d, 1.0d);

        LYRIC_OUTLINE_WIDTH = BUILDER
                .comment("歌词描边宽度（屏幕像素，0 表示关闭）")
                .defineInRange("lyricOutlineWidth", 1.0d, 0.0d, 4.0d);

        LYRIC_OUTLINE_OPACITY = BUILDER
                .comment("歌词描边不透明度，0.0（不可见）到 1.0（不透明）")
                .defineInRange("lyricOutlineOpacity", 0.0d, 0.0d, 1.0d);

        LYRIC_INNER_GLOW_WIDTH = BUILDER
                .comment("歌词内发光宽度（屏幕像素，0 表示关闭）")
                .defineInRange("lyricInnerGlowWidth", 3.0d, 0.0d, 16.0d);

        LYRIC_INNER_GLOW_OPACITY = BUILDER
                .comment("歌词内发光不透明度，0.0（不可见）到 1.0（不透明）")
                .defineInRange("lyricInnerGlowOpacity", 0.0d, 0.0d, 1.0d);

        LYRIC_FONT_SCALE = BUILDER
                .comment("歌词字体大小")
                .defineInRange("lyricCurrentScale", 1.5d, 0.4d, 2.0d);

        LYRIC_UNSUNG_ALPHA = BUILDER
                .comment("未唱字符的不透明度")
                .defineInRange("lyricUnsungAlpha", 1.0d, 0.0d, 1.0d);

        LYRIC_CONTEXT_ALPHA = BUILDER
                .comment("上下文歌词行的不透明度")
                .defineInRange("lyricContextAlpha", 0.75d, 0.0d, 1.0d);

        LYRIC_POSITION = BUILDER
                .comment("歌词位置：top/middle/bottom + left/center/right")
                .define("lyricPosition", "bottom_right");

        LYRIC_MAX_CHARS = BUILDER
                .comment("每行歌词的宽度上限（按显示字符单位：中文 1、英文 0.5）")
                .defineInRange("lyricMaxChars", 20, 5, 30);

        LYRIC_LINE_GAP = BUILDER
                .comment("歌词上下文之间的间距")
                .defineInRange("lyricLineGap", 10, 0, 30);

        LYRIC_TRANSLATION_SCALE = BUILDER
                .comment("翻译行的字号缩放")
                .defineInRange("lyricTranslationScale", 1.0d, 0.4d, 1.5d);

        LYRIC_TRANSLATION_ALPHA = BUILDER
                .comment("翻译行的不透明度")
                .defineInRange("lyricTranslationAlpha", 0.7d, 0.0d, 1.0d);

        LYRIC_OFFSET_X = BUILDER
                .comment("歌词的水平偏移（屏幕宽度百分比）")
                .defineInRange("lyricOffsetX", -30, -100.0d, 100.0d);

        LYRIC_OFFSET_Y = BUILDER
                .comment("歌词的垂直偏移（屏幕高度百分比）")
                .defineInRange("lyricOffsetY", -2, -100.0d, 100.0d);

        LYRIC_LINES = BUILDER
                .comment("水波预设显示的歌词行数（1–10）")
                .defineInRange("lyricLines", 5, 1, 10);

        LYRIC_COLOR = BUILDER
                .comment("歌词hex颜色（#RRGGBB）")
                .define("lyricColor", "#FFFFFF");

        LYRIC_FOLLOW_COVER = BUILDER
                .comment("从当前封面取歌词颜色")
                .define("lyricFollowCover", true);

        LYRIC_GRADIENT = BUILDER
                .comment("随当前歌词进度变化的渐变填充")
                .define("lyricGradient", true);

        LYRIC_GRADIENT_WIDTH = BUILDER
                .comment("第一段渐变宽度（深色到鲜艳），单位为字符宽度")
                .defineInRange("lyricGradientWidth", 1.5d, 0.5d, 8.0d);

        LYRIC_GRADIENT_WIDTH_2 = BUILDER
                .comment("第二段渐变宽度（鲜艳到浅色），单位为字符宽度")
                .defineInRange("lyricGradientWidth2", 1.5d, 0.5d, 8.0d);

        LYRIC_PRESET = BUILDER
                .comment("歌词效果预设：water（水波）或 fragments（3D 碎片）")
                .define("lyricPreset", "water");

        LYRIC_ALIGNMENT = BUILDER
                .comment("水波预设歌词对齐方式：left、center 或 right")
                .define("lyricAlignment", "left");

        BUILDER.pop();

        BUILDER.comment("外观").push("appearance");

        BACKGROUND_IMAGE = BUILDER
                .comment("自定义播放器卡片背景图（绝对路径，留空表示不使用）")
                .define("backgroundImage", "");

        APP_TITLE = BUILDER
                .comment("主界面标题")
                .define("appTitle", DEFAULT_APP_TITLE);

        UI_ACCENT_COLOR = BUILDER
                .comment("主界面强调色（#RRGGBB）")
                .define("uiAccentColor", "#9F9F9F");

        UI_ACCENT_PRESET = BUILDER
                .comment("当前选中的强调色预设：gray、white、red、yellow、green、purple 或 custom")
                .define("uiAccentPreset", "gray");

        UI_ACCENT_CUSTOM = BUILDER
                .comment("自定义强调色；用于设置页 add 图标背景和调色板初始值（#RRGGBB）")
                .define("uiAccentCustom", "#9F9F9F");

        BACKGROUND_BLUR = BUILDER
                .comment("背景模糊强度，0..1")
                .defineInRange("backgroundBlur", 0.0d, 0.0d, 1.0d);

        WEATHER_EFFECTS_ENABLED = BUILDER
                .comment("天气特效")
                .define("weatherEffectsEnabled", false);

        FOLLOW_GAMEGUI_ZOOM = BUILDER
                .comment("界面尺寸跟随游戏 GUI 缩放")
                .define("followGameguiZoom", true);

        CUSTOM_ZOOM_SCALE = BUILDER
                .comment("自定义界面缩放倍率（0.75 - 1.5，跟随游戏缩放打开时失效）")
                .defineInRange("customZoomScale", 1.0d, 0.75d, 1.5d);

        IMAGE_PICKER_PATH = BUILDER
                .comment("图片选择器上次打开的文件夹（留空使用默认）")
                .define("imagePickerPath", "");

        UI_FONT = BUILDER
                .comment("界面字体：follow 表示跟随游戏字体；否则为 file: 加 nanamusicplayer/fonts 下的文件名")
                .define("uiFont", "follow");

        LYRIC_FONT = BUILDER
                .comment("歌词字体：follow 表示跟随游戏字体；否则为 file: 加 nanamusicplayer/fonts 下的文件名")
                .define("lyricFont", "follow");

        BUILDER.pop();

        BUILDER.comment("键位").push("keys");

        PREV_SONG_MODIFIERS = BUILDER
                .comment("上一曲组合键的修饰键位掩码：Ctrl=2、Alt=4、Super=8（Shift 不再支持）")
                .defineInRange("prevSongModifiers", org.lwjgl.glfw.GLFW.GLFW_MOD_ALT, 1, 15);
        PREV_SONG_KEY = BUILDER
                .comment("上一曲组合键的最终按键（GLFW 键码），默认左方向键")
                .defineInRange("prevSongKey", org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT, 1, 1000);
        NEXT_SONG_MODIFIERS = BUILDER
                .comment("下一曲组合键的修饰键位掩码：Ctrl=2、Alt=4、Super=8（Shift 不再支持）")
                .defineInRange("nextSongModifiers", org.lwjgl.glfw.GLFW.GLFW_MOD_ALT, 1, 15);
        NEXT_SONG_KEY = BUILDER
                .comment("下一曲组合键的最终按键（GLFW 键码），默认右方向键")
                .defineInRange("nextSongKey", org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT, 1, 1000);

        BUILDER.pop();

        BUILDER.comment("调试").push("debug");

        DEBUG_LOG_ENABLED = BUILDER
                .comment("写入详细模组日志（同时启用日志页）")
                .define("logEnabled", false);

        BUILDER.pop();

        BUILDER.comment("缓存").push("cache");

        CACHE_LIMIT = BUILDER
                .comment("歌曲缓存大小上限：none、1G、2G 或 5G")
                .define("cacheLimit", "1G");

        BUILDER.pop();

        SPEC = BUILDER.build();
    }

    public static final ModConfigSpec SPEC;

    private MusicPlayerConfig() {
    }

    /** 当前音量，float 类型，范围 [0, 1]。 */
    public static float volume() {
        return VOLUME.get().floatValue();
    }

    /** 歌曲缓存大小上限（默认为 "1G"）。 */
    public static String cacheLimit() {
        String value = CACHE_LIMIT.get();
        return value == null || value.isBlank() ? "1G" : value;
    }

    /** 歌词外发光的高斯模糊半径（1..9）。 */
    public static float lyricGlowRadius() {
        return LYRIC_GLOW_RADIUS.get().floatValue();
    }

    public static float lyricOutlineWidth() {
        return LYRIC_OUTLINE_WIDTH.get().floatValue();
    }

    public static float lyricOutlineOpacity() {
        return LYRIC_OUTLINE_OPACITY.get().floatValue();
    }

    public static float lyricInnerGlowWidth() {
        return LYRIC_INNER_GLOW_WIDTH.get().floatValue();
    }

    public static float lyricInnerGlowOpacity() {
        return LYRIC_INNER_GLOW_OPACITY.get().floatValue();
    }

    public static void setLyricOutlineWidth(float value) {
        LYRIC_OUTLINE_WIDTH.set((double) Math.max(0f, Math.min(4f, value)));
        SPEC.save();
    }

    public static void setLyricOutlineOpacity(float value) {
        LYRIC_OUTLINE_OPACITY.set((double) Math.max(0f, Math.min(1f, value)));
        SPEC.save();
    }

    public static void setLyricInnerGlowWidth(float value) {
        LYRIC_INNER_GLOW_WIDTH.set((double) Math.max(0f, Math.min(16f, value)));
        SPEC.save();
    }

    public static void setLyricInnerGlowOpacity(float value) {
        LYRIC_INNER_GLOW_OPACITY.set((double) Math.max(0f, Math.min(1f, value)));
        SPEC.save();
    }

    /** 歌词字体大小（当前行与上下文行共用）。 */
    public static float lyricFontScale() {
        return LYRIC_FONT_SCALE.get().floatValue();
    }

    public static void setLyricFontScale(float value) {
        LYRIC_FONT_SCALE.set((double) Math.max(0.4f, Math.min(2.0f, value)));
        SPEC.save();
    }

    /** 歌词块的锚点，例如 {@code bottom_right}。 */
    public static String lyricPosition() {
        String value = LYRIC_POSITION.get();
        return value == null || value.isBlank() ? "bottom_center" : value;
    }

    public static void setLyricPosition(String value) {
        LYRIC_POSITION.set(value == null ? "bottom_center" : value);
        SPEC.save();
    }

    /** 歌词颜色，格式为 0xRRGGBB（值无效时回退为白色）。 */
    public static int lyricColor() {
        String value = LYRIC_COLOR.get();
        if (value == null) {
            return 0xFFFFFF;
        }
        String hex = value.trim();
        if (hex.startsWith("#")) {
            hex = hex.substring(1);
        }
        try {
            return Integer.parseInt(hex, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return 0xFFFFFF;
        }
    }

    public static void setLyricColor(int rgb) {
        LYRIC_COLOR.set(String.format("#%06X", rgb & 0xFFFFFF));
        SPEC.save();
    }

    /** 主界面当前强调色，格式为 0xRRGGBB。 */
    public static int uiAccentColor() {
        return parseUiColor(UI_ACCENT_COLOR.get(), 0x9F9F9F);
    }

    /** 主界面当前强调色对应的预设 id；custom 表示自定义颜色。 */
    public static String uiAccentPreset() {
        String value = UI_ACCENT_PRESET.get();
        return value == null || value.isBlank() ? "gray" : value.trim();
    }

    /** 最近一次自定义强调色，格式为 0xRRGGBB。 */
    public static int uiAccentCustomColor() {
        return parseUiColor(UI_ACCENT_CUSTOM.get(), 0x9F9F9F);
    }

    /** 同时保存当前强调色、预设 id 和自定义颜色。 */
    public static void setUiAccentSelection(int color, String preset, int customColor) {
        int rgb = color & 0xFFFFFF;
        UI_ACCENT_COLOR.set(String.format("#%06X", rgb));
        UI_ACCENT_PRESET.set(preset == null || preset.isBlank() ? "gray" : preset);
        UI_ACCENT_CUSTOM.set(String.format("#%06X", customColor & 0xFFFFFF));
        SPEC.save();
    }

    private static int parseUiColor(String value, int fallback) {
        if (value == null) {
            return fallback;
        }
        String hex = value.trim();
        if (hex.startsWith("#")) {
            hex = hex.substring(1);
        }
        try {
            return Integer.parseInt(hex, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 自定义播放器卡片背景图片路径。 */
    public static String backgroundImage() {
        String value = BACKGROUND_IMAGE.get();
        return value == null ? "" : value;
    }

    /** 主窗口标题；为空时回退为内置名称，超出 12 个显示宽度单位时按显示宽度截断。 */
    public static String appTitle() {
        String value = APP_TITLE.get();
        if (value == null || value.isBlank()) {
            return DEFAULT_APP_TITLE;
        }
        value = value.trim();
        return TextWidthLimit.limit(value, 12f);
    }

    public static void setAppTitle(String value) {
        String title = value == null ? "" : value.trim();
        title = TextWidthLimit.limit(title, 12f);
        APP_TITLE.set(title.isEmpty() ? DEFAULT_APP_TITLE : title);
        SPEC.save();
    }

    public static void setBackgroundImage(String path) {
        BACKGROUND_IMAGE.set(path == null ? "" : path);
        SPEC.save();
    }

    /** 详细模组日志开关。 */
    public static boolean debugLogEnabled() {
        return DEBUG_LOG_ENABLED.get();
    }

    public static void setDebugLogEnabled(boolean value) {
        DEBUG_LOG_ENABLED.set(value);
        SPEC.save();
    }

    /** 图片选择器上次使用的文件夹（从未使用时为 ""）。 */
    public static String imagePickerPath() {
        String value = IMAGE_PICKER_PATH.get();
        return value == null ? "" : value;
    }

    public static void setImagePickerPath(String path) {
        IMAGE_PICKER_PATH.set(path == null ? "" : path);
        SPEC.save();
    }

    /** 界面字体选择值：{@code follow} 或 {@code file:字体文件名}。 */
    public static String uiFontSelection() {
        String value = UI_FONT.get();
        return value == null || value.isBlank() ? "follow" : value;
    }

    public static void setUiFontSelection(String value) {
        UI_FONT.set(value == null || value.isBlank() ? "follow" : value);
        SPEC.save();
    }

    /** 歌词字体选择值：{@code follow} 或 {@code file:字体文件名}。 */
    public static String lyricFontSelection() {
        String value = LYRIC_FONT.get();
        return value == null || value.isBlank() ? "follow" : value;
    }

    public static void setLyricFontSelection(String value) {
        LYRIC_FONT.set(value == null || value.isBlank() ? "follow" : value);
        SPEC.save();
    }

    public static boolean followGameguiZoom() {
        return FOLLOW_GAMEGUI_ZOOM.get();
    }

    public static void setFollowGameguiZoom(boolean value) {
        FOLLOW_GAMEGUI_ZOOM.set(value);
        SPEC.save();
    }

    /** 界面缩放倍率（1.0 为默认值）。 */
    public static float customZoomScale() {
        return (float) (double) CUSTOM_ZOOM_SCALE.get();
    }

    public static void setCustomZoomScale(float value) {
        CUSTOM_ZOOM_SCALE.set((double) Math.max(0.75f, Math.min(1.5f, value)));
        SPEC.save();
    }

    public static float backgroundBlur() {
        return (float) (double) BACKGROUND_BLUR.get();
    }

    public static void setBackgroundBlur(float value) {
        BACKGROUND_BLUR.set((double) Math.max(0f, Math.min(1f, value)));
        SPEC.save();
    }

    /** 主界面天气特效开关。 */
    public static boolean weatherEffectsEnabled() {
        return WEATHER_EFFECTS_ENABLED.get();
    }

    public static void setWeatherEffectsEnabled(boolean value) {
        WEATHER_EFFECTS_ENABLED.set(value);
        SPEC.save();
    }

    public static boolean lyricFollowCover() {
        return LYRIC_FOLLOW_COVER.get();
    }

    public static void setLyricFollowCover(boolean enabled) {
        LYRIC_FOLLOW_COVER.set(enabled);
        SPEC.save();
    }

    public static boolean lyricGradient() {
        return LYRIC_GRADIENT.get();
    }

    public static void setLyricGradient(boolean enabled) {
        LYRIC_GRADIENT.set(enabled);
        SPEC.save();
    }

    public static float lyricGradientWidth() {
        return LYRIC_GRADIENT_WIDTH.get().floatValue();
    }

    public static void setLyricGradientWidth(float value) {
        LYRIC_GRADIENT_WIDTH.set((double) Math.max(0.5f, Math.min(8f, value)));
        SPEC.save();
    }

    public static float lyricGradientWidth2() {
        return LYRIC_GRADIENT_WIDTH_2.get().floatValue();
    }

    public static void setLyricGradientWidth2(float value) {
        LYRIC_GRADIENT_WIDTH_2.set((double) Math.max(0.5f, Math.min(8f, value)));
        SPEC.save();
    }

    public static String lyricPreset() {
        String value = LYRIC_PRESET.get();
        return value == null || value.isBlank() ? "water" : value;
    }

    public static void setLyricPreset(String value) {
        LYRIC_PRESET.set(value == null || value.isBlank() ? "water" : value);
        SPEC.save();
    }

    /** 水波预设的歌词对齐方式：left、center 或 right。 */
    public static String lyricAlignment() {
        String value = LYRIC_ALIGNMENT.get();
        if ("center".equalsIgnoreCase(value) || "right".equalsIgnoreCase(value)) {
            return value.toLowerCase(java.util.Locale.ROOT);
        }
        return "left";
    }

    public static void setLyricAlignment(String value) {
        String alignment = value == null ? "" : value.toLowerCase(java.util.Locale.ROOT);
        if (!"center".equals(alignment) && !"right".equals(alignment)) {
            alignment = "left";
        }
        LYRIC_ALIGNMENT.set(alignment);
        SPEC.save();
    }

    /** 是否在当前曲目结束前预加载下一首。 */
    public static boolean preloadEnabled() {
        return PRELOAD.get();
    }

    public static void setPreloadEnabled(boolean enabled) {
        PRELOAD.set(enabled);
        SPEC.save();
    }

    /** 是否启用“百万收藏”推荐歌单。 */
    public static boolean millionPlaylistEnabled() {
        return MILLION_PLAYLIST_ENABLED.get();
    }

    public static void setMillionPlaylistEnabled(boolean enabled) {
        MILLION_PLAYLIST_ENABLED.set(enabled);
        SPEC.save();
    }

    /** 是否启用“每日30首”推荐歌单。 */
    public static boolean daily30PlaylistEnabled() {
        return DAILY30_PLAYLIST_ENABLED.get();
    }

    public static void setDaily30PlaylistEnabled(boolean enabled) {
        DAILY30_PLAYLIST_ENABLED.set(enabled);
        SPEC.save();
    }

    /** 翻译歌词行的字体缩放。 */
    public static float lyricTranslationScale() {
        return LYRIC_TRANSLATION_SCALE.get().floatValue();
    }

    public static void setLyricTranslationScale(float value) {
        LYRIC_TRANSLATION_SCALE.set((double) Math.max(0.4f, Math.min(1.5f, value)));
        SPEC.save();
    }

    public static float lyricTranslationAlpha() {
        return LYRIC_TRANSLATION_ALPHA.get().floatValue();
    }

    public static void setLyricTranslationAlpha(float value) {
        LYRIC_TRANSLATION_ALPHA.set((double) Math.max(0f, Math.min(1f, value)));
        SPEC.save();
    }

    /** 歌词行之间的间距，单位为像素。 */
    public static int lyricLineGap() {
        return Math.max(0, Math.min(30, LYRIC_LINE_GAP.get()));
    }

    public static void setLyricLineGap(int value) {
        LYRIC_LINE_GAP.set((int) Math.max(0, Math.min(30, value)));
        SPEC.save();
    }

    /** 歌词块的水平偏移，单位为屏幕宽度的百分比。 */
    public static float lyricOffsetX() {
        return LYRIC_OFFSET_X.get().floatValue();
    }

    public static void setLyricOffsetX(float value) {
        LYRIC_OFFSET_X.set((double) Math.max(-100f, Math.min(100f, value)));
        SPEC.save();
    }

    /** 歌词块的垂直偏移，单位为屏幕高度的百分比。 */
    public static float lyricOffsetY() {
        return LYRIC_OFFSET_Y.get().floatValue();
    }

    public static void setLyricOffsetY(float value) {
        LYRIC_OFFSET_Y.set((double) Math.max(-100f, Math.min(100f, value)));
        SPEC.save();
    }

    /** 歌词块的宽度，以字符为单位。 */
    public static int lyricMaxChars() {
        return Math.max(5, Math.min(80, LYRIC_MAX_CHARS.get()));
    }

    public static void setLyricMaxChars(int value) {
        LYRIC_MAX_CHARS.set((int) Math.max(5, Math.min(80, value)));
        SPEC.save();
    }

    /** 上下文歌词行的透明度（0 为隐藏）。 */
    public static float lyricContextAlpha() {
        return LYRIC_CONTEXT_ALPHA.get().floatValue();
    }

    public static void setLyricContextAlpha(float value) {
        LYRIC_CONTEXT_ALPHA.set((double) Math.max(0f, Math.min(1f, value)));
        SPEC.save();
    }

    /** 尚未唱到的字符的透明度（0 为不可见，1 为纯白）。 */
    public static float lyricUnsungAlpha() {
        return LYRIC_UNSUNG_ALPHA.get().floatValue();
    }

    public static void setLyricUnsungAlpha(float value) {
        LYRIC_UNSUNG_ALPHA.set((double) Math.max(0f, Math.min(1f, value)));
        SPEC.save();
    }

    /** 同时显示的歌词行数。 */
    public static int lyricLines() {
        return Math.max(1, Math.min(10, LYRIC_LINES.get()));
    }

    public static void setLyricLines(int value) {
        LYRIC_LINES.set((int) Math.max(1, Math.min(10, value)));
        SPEC.save();
    }

    /** 保存歌词外发光半径并持久化。 */
    public static void setLyricGlowRadius(float value) {
        LYRIC_GLOW_RADIUS.set((double) Math.max(1f, Math.min(9f, value)));
        SPEC.save();
    }

    /** 歌词外发光的不透明度，范围 [0, 1]。 */
    public static float lyricGlowStrength() {
        return LYRIC_GLOW_STRENGTH.get().floatValue();
    }

    /** 保存歌词外发光不透明度并持久化。 */
    public static void setLyricGlowStrength(float value) {
        LYRIC_GLOW_STRENGTH.set((double) Math.max(0f, Math.min(1f, value)));
        SPEC.save();
    }

    /** 保存缓存大小上限并持久化。 */
    public static void setCacheLimit(String limit) {
        CACHE_LIMIT.set(limit == null ? "1G" : limit);
        SPEC.save();
    }

    /** 当前播放模式（sequence、shuffle 或 repeat_one）。 */
    public static String playMode() {
        return PLAY_MODE.get();
    }

    public static boolean lyrics() {
        return LYRICS.get();
    }

    public static String quality() {
        return QUALITY.get();
    }

    /** 获取歌曲 URL 请求使用的流类型：128、320 或 flac。 */
    public static String qualityStreamType() {
        return switch (QUALITY.get()) {
            case "SQ" -> "flac";
            case "HQ" -> "320";
            default -> "128";
        };
    }

    /**
     * QQ 账号（用于「我的歌单」）。配置里保存的是 {@link LocalCrypto} 密文；
     * 旧版本的明文值会在首次读取时自动迁移。
     */
    public static String qqUin() {
        String cached = cachedQqUin;
        if (cached != null) {
            return cached;
        }
        String value = "";
        String stored = QQ_UIN.get();
        if (stored != null && !stored.isBlank()) {
            if (LocalCrypto.isEncrypted(stored)) {
                String plain = LocalCrypto.decryptString(stored, QQ_UIN_CONTEXT);
                if (plain != null) {
                    value = plain.trim();
                }
            } else {
                value = stored.trim();
                String encrypted = LocalCrypto.encryptString(value, QQ_UIN_CONTEXT);
                if (encrypted != null) {
                    QQ_UIN.set(encrypted);
                    SPEC.save();
                }
            }
        }
        if (value.isEmpty()) {
            // 配置项被删除时，仍可从加密的登录文件恢复账号显示与登录状态。
            LoginStore.Data saved = LoginStore.load();
            if (saved != null && saved.uin() != null) {
                value = saved.uin().trim();
            }
        }
        cachedQqUin = value;
        return value;
    }

    /** 加密保存 QQ 号并持久化（空字符串表示未登录）。 */
    public static void setQqUin(String uin) {
        String value = uin == null ? "" : uin.trim();
        cachedQqUin = value;
        String stored = "";
        if (!value.isEmpty()) {
            String encrypted = LocalCrypto.encryptString(value, QQ_UIN_CONTEXT);
            if (encrypted != null) {
                stored = encrypted;
            }
        }
        QQ_UIN.set(stored);
        SPEC.save();
    }

    /** 保存新的音量值并写入磁盘。 */
    public static void setVolume(float value) {
        float clamped = Math.max(0f, Math.min(1f, value));
        VOLUME.set((double) clamped);
        SPEC.save();
    }

    public static void setPlayMode(String mode) {
        PLAY_MODE.set(mode);
        SPEC.save();
    }

    public static void setLyrics(boolean enabled) {
        LYRICS.set(enabled);
        SPEC.save();
    }

    public static int prevSongModifiers() {
        return PREV_SONG_MODIFIERS.get();
    }

    public static int prevSongKey() {
        return PREV_SONG_KEY.get();
    }

    public static int nextSongModifiers() {
        return NEXT_SONG_MODIFIERS.get();
    }

    public static int nextSongKey() {
        return NEXT_SONG_KEY.get();
    }

    /** 持久化上一曲组合键。界面捕获时会保证修饰键非空。 */
    public static void setPrevSongCombo(int modifiers, int keyCode) {
        PREV_SONG_MODIFIERS.set(modifiers);
        PREV_SONG_KEY.set(keyCode);
        SPEC.save();
    }

    /** 持久化下一曲组合键。界面捕获时会保证修饰键非空。 */
    public static void setNextSongCombo(int modifiers, int keyCode) {
        NEXT_SONG_MODIFIERS.set(modifiers);
        NEXT_SONG_KEY.set(keyCode);
        SPEC.save();
    }

    public static void setQuality(String quality) {
        QUALITY.set(quality);
        SPEC.save();
    }
}

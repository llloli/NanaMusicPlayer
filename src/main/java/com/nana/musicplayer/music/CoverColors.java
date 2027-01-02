package com.nana.musicplayer.music;

import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.config.MusicPlayerConfig;
import com.nana.musicplayer.music.SongInfo;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 封面主色，用于开启“跟随封面”时的歌词颜色。
 *
 * <p>读取已下载的封面文件（{@code nanamusicplayer/cache/covers/*.covers}），
 * 对缩小采样后的像素做中位切分（median-cut）量化为 8 个颜色盒，再转换到 Oklch 空间选择颜色：
 * 先取像素最多的盒；若它是低彩度或极亮/极暗的中性色，则改为选择面积足够大的彩色盒。
 * 选中盒仍为中性色，或低彩度、极亮/极暗像素占画面大部分时，不强行染色，
 * 改用浅灰底色、中灰过渡、深灰进度的固定灰阶调色板。
 * 没有封面或无法读取时回退为白色。</p>
 */
public final class CoverColors {

    private static final int NEUTRAL_BASE = 0xD3D3D3;
    private static final int NEUTRAL_MID = 0x8C8C8C;
    private static final int NEUTRAL_PROGRESS = 0x4A4A4A;
    private static final float LARGE_NEUTRAL_RATIO = 0.9f;
    private static final Map<String, Palette> CACHE = new ConcurrentHashMap<>();

    private CoverColors() {
    }

    /** 歌词调色板：未唱底色、已唱进度色，以及三段进度渐变的颜色。 */
    public record Palette(int base, int progress, int gradientDark, int gradientMid,
                          int gradientEnd) {
    }

    /** 以单个颜色生成普通调色板（底色和进度色相同，渐变由色相做深浅）。 */
    public static Palette fromBase(int rgb) {
        return new Palette(rgb, rgb,
                coverHsb(rgb, 0.9f, 0.70f),
                coverHsb(rgb, 0.5f, 1.00f),
                coverHsb(rgb, 0.3f, 0.70f));
    }

    /** 保留底色色相并应用固定的 HSB 饱和度/亮度；灰色保持零饱和度。 */
    private static int coverHsb(int rgb, float saturation, float brightness) {
        float[] hsb = java.awt.Color.RGBtoHSB(
                (rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, null);
        // 白/灰色没有色相，强制饱和度会把它染成红色（hue=0 就是红）：这类颜色只调亮度。
        float sat = hsb[1] < 0.01f ? 0f : saturation;
        return java.awt.Color.HSBtoRGB(hsb[0], sat, brightness) & 0xFFFFFF;
    }

    /** 当前播放歌曲的颜色（无歌曲或未知时为白色）。 */
    public static int forCurrentSong() {
        return currentPalette().progress();
    }

    /** 当前播放歌曲的完整歌词调色板。 */
    public static Palette currentPalette() {
        try {
            // 通过共享的 MusicLibrary controller 获取正在播放的歌曲，
            // 使封面取色跟随当前播放状态。
            var song = MusicLibrary.get().controller().startedSong();
            return song == null ? normal(0xFFFFFF) : paletteForSong(song);
        } catch (Exception error) {
            return normal(0xFFFFFF);
        }
    }

    /** 当前歌曲是否存在实际缓存的封面图片。 */
    public static boolean hasCurrentCover() {
        try {
            var song = MusicLibrary.get().controller().startedSong();
            if (song == null || song.coverUrl() == null || song.coverUrl().isBlank()) {
                return false;
            }
            return Files.isRegularFile(MusicCache.coverFile(song.coverUrl() + "#0.14"));
        } catch (Exception error) {
            return false;
        }
    }

    /** 歌曲封面的主色，按封面 URL 缓存。 */
    public static int forSong(SongInfo song) {
        return paletteForSong(song).progress();
    }

    /** 任意图片的主色，供背景图等非封面取色场景复用同一套量化规则。 */
    public static int forImage(BufferedImage image) {
        if (image == null) {
            return 0xFFFFFF;
        }
        return dominant(image).progress() & 0xFFFFFF;
    }

    private static Palette paletteForSong(SongInfo song) {
        if (song == null || song.coverUrl() == null || song.coverUrl().isBlank()) {
            return normal(0xFFFFFF);
        }
        String url = song.coverUrl();
        Palette cached = CACHE.get(url);
        if (cached != null) {
            return cached;
        }
        Palette palette = normal(0xFFFFFF);
        try {
            // CoverLoader 以 "url#<cornerRatio>" 保存封面（普通封面为 0.14）；
            // 直接用裸 URL 会匹配不到缓存文件。
            Path file = MusicCache.coverFile(url + "#0.14");
            if (Files.isRegularFile(file)) {
                BufferedImage image = ImageIO.read(file.toFile());
                if (image != null) {
                    palette = dominant(image);
                }
            }
        } catch (Exception error) {
            NanaMusicPlayer.LOGGER.info("[music] cover colour failed: {}", error.getMessage());
        }
        CACHE.put(url, palette);
        NanaMusicPlayer.LOGGER.info("[music] cover colour {} -> #{}",
                url, String.format("%06X", palette.progress()));
        return palette;
    }

    private static Palette normal(int rgb) {
        return fromBase(rgb);
    }

    private static Palette dominant(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        if (width <= 0 || height <= 0) {
            return normal(0xFFFFFF);
        }

        List<Integer> pixels = new ArrayList<>();
        int stepX = Math.max(1, width / 32);
        int stepY = Math.max(1, height / 32);
        for (int y = 0; y < height; y += stepY) {
            for (int x = 0; x < width; x += stepX) {
                int argb = image.getRGB(x, y);
                if (((argb >>> 24) & 0xFF) < 128) {
                    continue;
                }
                pixels.add(argb & 0xFFFFFF);
            }
        }
        if (pixels.isEmpty()) {
            return normal(0xFFFFFF);
        }
        final int sampleCount = pixels.size();

        // 中位切分：沿采样像素中跨度最大的 RGB 通道递归切分。
        // 8 个颜色盒足以分离背景色与主体强调色。
        List<List<Integer>> boxes = new ArrayList<>();
        boxes.add(pixels);
        while (boxes.size() < 8) {
            int splitBox = -1;
            int splitChannel = 0;
            int splitRange = 0;
            for (int i = 0; i < boxes.size(); i++) {
                List<Integer> box = boxes.get(i);
                if (box.size() < 2) {
                    continue;
                }
                for (int channel = 0; channel < 3; channel++) {
                    int min = 255;
                    int max = 0;
                    for (int rgb : box) {
                        int value = channel(rgb, channel);
                        min = Math.min(min, value);
                        max = Math.max(max, value);
                    }
                    int range = max - min;
                    if (range > splitRange) {
                        splitRange = range;
                        splitBox = i;
                        splitChannel = channel;
                    }
                }
            }
            if (splitBox < 0 || splitRange == 0) {
                break;
            }
            List<Integer> box = boxes.get(splitBox);
            final int channel = splitChannel;
            box.sort(Comparator.comparingInt(rgb -> channel(rgb, channel)));
            int mid = box.size() / 2;
            List<Integer> right = new ArrayList<>(box.subList(mid, box.size()));
            box.subList(mid, box.size()).clear();
            boxes.add(right);
        }

        List<BoxStats> stats = new ArrayList<>();
        int best = -1;
        for (List<Integer> box : boxes) {
            if (box.isEmpty()) {
                continue;
            }
            int r = 0;
            int g = 0;
            int b = 0;
            for (int rgb : box) {
                r += (rgb >> 16) & 0xFF;
                g += (rgb >> 8) & 0xFF;
                b += rgb & 0xFF;
            }
            int count = box.size();
            r /= count;
            g /= count;
            b /= count;
            Oklch oklch = toOklch(r, g, b);
            stats.add(new BoxStats(r, g, b, count,
                    oklch.lightness(), oklch.chroma(), oklch.hue()));
            if (best < 0 || count > stats.get(best).count()) {
                best = stats.size() - 1;
            }
        }
        if (stats.isEmpty() || best < 0) {
            return normal(0xFFFFFF);
        }

        int chosen = best;
        BoxStats dominant = stats.get(best);
        if (isNeutral(dominant)) {
            // 低彩度或极亮/极暗的颜色盒：优先选择面积最大的彩色盒，
            // 但要求其面积足够大，避免极小的强调色胜出。
            int minCount = Math.max(4, Math.round(sampleCount * 0.12f));
            int chromatic = -1;
            for (int i = 0; i < stats.size(); i++) {
                BoxStats stat = stats.get(i);
                if (stat.count() < minCount || stat.chroma() < 0.02f
                        || stat.lightness() < 0.20f || stat.lightness() > 0.95f) {
                    continue;
                }
                if (chromatic < 0 || stat.count() > stats.get(chromatic).count()) {
                    chromatic = i;
                }
            }
            if (chromatic >= 0) {
                chosen = chromatic;
            }
        }

        BoxStats color = stats.get(chosen);
        // 只有低彩度灰度像素达到足够大的面积占比，才使用黑白灰阶方案；
        // 单个主色接近中性但画面并非大面积灰度时，仍按彩色封面取色。
        if (hasLargeNeutralArea(stats, sampleCount)) {
            return new Palette(NEUTRAL_BASE, NEUTRAL_PROGRESS,
                    NEUTRAL_PROGRESS, NEUTRAL_MID, NEUTRAL_BASE);
        }
        float hue = color.chroma() < 0.004f
                ? (float) Math.toRadians(264f) : color.hue();
        // 对比度修正：避免颜色接近纯黑/纯白，并保留足够的彩度以形成可见渐变。
        float lightness = color.lightness();
        if (lightness < 0.55f) {
            lightness = 0.68f;
        } else if (lightness > 0.88f) {
            lightness = 0.80f;
        }
        lightness = Math.max(0.55f, Math.min(0.85f, lightness));
        float chroma = Math.max(0.075f, Math.min(0.20f, color.chroma() * 1.12f));
        int rgb = fromOklch(lightness, chroma, hue);
        return fromBase(rgb);
    }

    private static boolean hasLargeNeutralArea(List<BoxStats> stats, int sampleCount) {
        int neutral = 0;
        for (BoxStats stat : stats) {
            // 黑白照片也会包含大量中灰阴影，不能只看极亮/极暗像素；
            // 这里按 Oklch 彩度判断是否属于灰度区域。
            if (stat.chroma() < 0.015f) {
                neutral += stat.count();
            }
        }
        return neutral >= Math.round(sampleCount * LARGE_NEUTRAL_RATIO);
    }

    private static boolean isNeutral(BoxStats color) {
        return color.chroma() < 0.02f || color.lightness() < 0.20f
                || color.lightness() > 0.95f;
    }

    private static Oklch toOklch(int r8, int g8, int b8) {
        float r = toLinear(r8 / 255f);
        float g = toLinear(g8 / 255f);
        float b = toLinear(b8 / 255f);
        float l = 0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b;
        float m = 0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b;
        float s = 0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b;
        l = (float) Math.cbrt(l);
        m = (float) Math.cbrt(m);
        s = (float) Math.cbrt(s);
        float lightness = 0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s;
        float a = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s;
        float bb = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s;
        return new Oklch(lightness, (float) Math.hypot(a, bb), (float) Math.atan2(bb, a));
    }

    private static int fromOklch(float lightness, float chroma, float hue) {
        float c = chroma;
        for (int attempt = 0; attempt < 24; attempt++) {
            float a = c * (float) Math.cos(hue);
            float b = c * (float) Math.sin(hue);
            float l = lightness + 0.3963377774f * a + 0.2158037573f * b;
            float m = lightness - 0.1055613458f * a - 0.0638541728f * b;
            float s = lightness - 0.0894841775f * a - 1.2914855480f * b;
            l = l * l * l;
            m = m * m * m;
            s = s * s * s;
            float r = 4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s;
            float g = -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s;
            float blue = -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s;
            if (inGamut(r) && inGamut(g) && inGamut(blue)) {
                return pack(r, g, blue);
            }
            c *= 0.94f;
        }
        return pack(clamp01(oklabLinear(lightness, c, hue, 0)),
                clamp01(oklabLinear(lightness, c, hue, 1)),
                clamp01(oklabLinear(lightness, c, hue, 2)));
    }

    private static boolean inGamut(float value) {
        return value >= -0.0005f && value <= 1.0005f;
    }

    private static float oklabLinear(float lightness, float chroma, float hue, int channel) {
        float a = chroma * (float) Math.cos(hue);
        float b = chroma * (float) Math.sin(hue);
        float l = lightness + 0.3963377774f * a + 0.2158037573f * b;
        float m = lightness - 0.1055613458f * a - 0.0638541728f * b;
        float s = lightness - 0.0894841775f * a - 1.2914855480f * b;
        l = l * l * l;
        m = m * m * m;
        s = s * s * s;
        return switch (channel) {
            case 0 -> 4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s;
            case 1 -> -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s;
            default -> -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s;
        };
    }

    private static int pack(float r, float g, float b) {
        int red = Math.round(toSrgb(clamp01(r)) * 255f);
        int green = Math.round(toSrgb(clamp01(g)) * 255f);
        int blue = Math.round(toSrgb(clamp01(b)) * 255f);
        return (red << 16) | (green << 8) | blue;
    }

    private static float toLinear(float value) {
        return value <= 0.04045f
                ? value / 12.92f
                : (float) Math.pow((value + 0.055f) / 1.055f, 2.4);
    }

    private static float toSrgb(float value) {
        return value <= 0.0031308f
                ? value * 12.92f
                : 1.055f * (float) Math.pow(value, 1.0 / 2.4) - 0.055f;
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static int channel(int rgb, int channel) {
        return switch (channel) {
            case 0 -> (rgb >> 16) & 0xFF;
            case 1 -> (rgb >> 8) & 0xFF;
            default -> rgb & 0xFF;
        };
    }

    private record Oklch(float lightness, float chroma, float hue) {
    }

    private record BoxStats(int r, int g, int b, int count,
                            float lightness, float chroma, float hue) {
    }

    /** 清空颜色缓存（封面缓存被清理时调用）。 */
    public static void clearCache() {
        CACHE.clear();
    }
}

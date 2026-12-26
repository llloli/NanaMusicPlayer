package com.nana.musicplayer.music;

import com.nana.musicplayer.NanaMusicPlayer;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 加载并缓存当前播放歌曲的 QRC（逐字）歌词。
 *
 * <p>磁盘缓存位于 {@code nanamusicplayer/cache/lyrics/<mid>.qrc}，翻译歌词位于
 * {@code <mid>.trans}。缓存缺失时通过 {@link MusicLibrary#get()} 的当前 {@link MusicSource}
 * 直接下载并写回磁盘；再次播放同一首歌时会从缓存加载，翻译歌词若已缓存也会一并读取。</p>
 */
public final class LyricManager {

    private static final Map<String, QrcLyric> CACHE = new ConcurrentHashMap<>();
    private static final java.util.concurrent.ExecutorService LOADER =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "NanaMusic-Lyric");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY);
                return thread;
            });

    private static volatile String currentMid = "";
    private static volatile QrcLyric current = QrcLyric.parse("");
    private static final java.util.List<Translation> TRANSLATIONS = new java.util.ArrayList<>();

    /** 一行翻译歌词（LRC 时间戳 + 文本）。 */
    public record Translation(long timeMs, String text) {
    }

    /** 与歌词行匹配的翻译；没有时返回 ""。 */
    public static String translationFor(long lineStartMs) {
        String best = "";
        long bestDistance = Long.MAX_VALUE;
        for (Translation translation : new java.util.ArrayList<>(TRANSLATIONS)) {
            long distance = Math.abs(translation.timeMs() - lineStartMs);
            if (distance <= 1200 && distance < bestDistance) {
                bestDistance = distance;
                best = translation.text();
            }
        }
        return best;
    }

    private static java.util.List<Translation> parseTranslations(String lrc) {
        java.util.List<Translation> parsed = new java.util.ArrayList<>();
        if (lrc == null || lrc.isBlank()) {
            return parsed;
        }
        java.util.regex.Pattern pattern =
                java.util.regex.Pattern.compile("^\\[(\\d+):(\\d+(?:\\.\\d+)?)](.*)$");
        for (String raw : lrc.split("\n")) {
            java.util.regex.Matcher matcher = pattern.matcher(raw.trim());
            if (!matcher.matches()) {
                continue;
            }
            long minutes = Long.parseLong(matcher.group(1));
            double seconds = Double.parseDouble(matcher.group(2));
            long ms = minutes * 60_000L + Math.round(seconds * 1000.0);
            String line = matcher.group(3).trim();
            if (!line.isEmpty() && !line.equals("//")) {
                parsed.add(new Translation(ms, line));
            }
        }
        parsed.sort(java.util.Comparator.comparingLong(Translation::timeMs));
        return parsed;
    }

    private LyricManager() {
    }

    /** 当前歌曲的歌词（加载完成前或歌曲没有歌词时为空）。 */
    public static QrcLyric current() {
        return current;
    }

    public static String currentMid() {
        return currentMid;
    }

    /** 给定歌曲 mid 对应的翻译歌词缓存路径。 */
    private static Path translationFile(String mid) {
        return file(mid).resolveSibling(mid + ".trans");
    }

    /** 从磁盘加载或下载歌曲的翻译歌词并应用。 */
    private static void ensureTranslations(String mid) {
        TRANSLATIONS.clear();
        Path transFile = translationFile(mid);
        if (Files.isRegularFile(transFile)) {
            try {
                applyTranslations(mid, Files.readString(transFile, StandardCharsets.UTF_8));
                return;
            } catch (Exception ignored) {
                // 缓存无法读取：重新下载
            }
        }
        CompletableFuture.supplyAsync(() -> {
            try {
                String trans = MusicLibrary.get().source()
                        .fetchLyricTrans(mid).get(20, TimeUnit.SECONDS);
                if (trans != null && !trans.isBlank()) {
                    try {
                        Files.createDirectories(transFile.getParent());
                        Files.writeString(transFile, trans, StandardCharsets.UTF_8);
                    } catch (Exception ignored) {
                        // 缓存写入尽力而为
                    }
                }
                return trans == null ? "" : trans;
            } catch (Exception error) {
                NanaMusicPlayer.LOGGER.info("[music] translation download failed for {}: {}",
                        mid, error.getMessage());
                return "";
            }
        }, LOADER).thenAccept(trans -> applyTranslations(mid, trans));
    }

    private static void applyTranslations(String mid, String trans) {
        var translations = parseTranslations(trans);
        Minecraft.getInstance().execute(() -> {
            if (mid.equals(currentMid)) {
                TRANSLATIONS.clear();
                TRANSLATIONS.addAll(translations);
                NanaMusicPlayer.LOGGER.info("[music] translations for {}: {}",
                        mid, translations.size());
            }
        });
    }

    /** 清空内存中的歌词（磁盘文件由设置界面删除）。 */
    public static void clearCache() {
        CACHE.clear();
        TRANSLATIONS.clear();
        current = QrcLyric.parse("");
        currentMid = "";
    }

    /** 切换到指定歌曲并开始加载其歌词（优先使用磁盘缓存）。 */
    public static void load(SongInfo song) {
        String mid = song == null ? "" : song.mid();
        String title = song == null || song.title() == null ? "" : song.title();
        String artist = song == null || song.artist() == null ? "" : song.artist();
        if (mid.equals(currentMid)) {
            return;
        }
        currentMid = mid;
        if (mid.isBlank()) {
            current = QrcLyric.parse("");
            return;
        }
        QrcLyric cached = CACHE.get(mid);
        if (cached != null) {
            current = cached;
            ensureTranslations(mid);
            return;
        }
        current = QrcLyric.parse("");
        Path file = file(mid);
        if (Files.isRegularFile(file)) {
            try {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                // 旧版本可能把未解密的 hex 写进缓存（没有 XML/LRC 特征），这里丢弃并重新下载。
                if (!content.contains("<QrcInfos") && !content.contains("[")) {
                    throw new IllegalArgumentException("stale lyric cache");
                }
                QrcLyric lyric = QrcLyric.parse(content, title, artist);
                CACHE.put(mid, lyric);
                if (mid.equals(currentMid)) {
                    current = lyric;
                }
                ensureTranslations(mid);
                return;
            } catch (Exception ignored) {
                // 缓存无法读取：继续下面的重新下载流程
            }
        }
        CompletableFuture.supplyAsync(() -> {
            String qrc = "";
            String trans = "";
            try {
                var source = MusicLibrary.get().source();
                qrc = source.fetchLyricQrc(mid).get(20, TimeUnit.SECONDS);
                trans = source.fetchLyricTrans(mid).get(20, TimeUnit.SECONDS);
            } catch (Exception error) {
                NanaMusicPlayer.LOGGER.info("[music] lyric download failed for {}: {}",
                        mid, error.getMessage());
            }
            return new String[]{qrc, trans};
        }, LOADER).thenAccept(bundle -> {
            String qrc = bundle[0];
            String trans = bundle[1];
            if (qrc == null || qrc.isBlank()) {
                return;
            }
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, qrc, StandardCharsets.UTF_8);
            } catch (Exception ignored) {
                // 缓存写入尽力而为
            }
            QrcLyric lyric = QrcLyric.parse(qrc, title, artist);
            var translations = parseTranslations(trans);
            if (trans != null && !trans.isBlank()) {
                try {
                    Path transFile = translationFile(mid);
                    Files.createDirectories(transFile.getParent());
                    Files.writeString(transFile, trans, StandardCharsets.UTF_8);
                } catch (Exception ignored) {
                    // 缓存写入尽力而为
                }
            }
            CACHE.put(mid, lyric);
            Minecraft.getInstance().execute(() -> {
                if (mid.equals(currentMid)) {
                    current = lyric;
                    TRANSLATIONS.clear();
                    TRANSLATIONS.addAll(translations);
                    NanaMusicPlayer.LOGGER.info("[music] lyric loaded for {}: {} lines, {} translations",
                            mid, lyric.lines().size(), translations.size());
                }
            });
        });
    }

    private static Path file(String mid) {
        return MusicCache.lyricsDir().resolve(mid + ".qrc");
    }
}

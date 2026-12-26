package com.nana.musicplayer.music;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.nana.musicplayer.NanaMusicPlayer;

import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 可播放性结果的持久化缓存（{@code meta/playable-v2.json}）。
 *
 * <p>每首歌有三种状态：</p>
 * <ul>
 *     <li>{@code "ok"} — 存在可播放 URL；</li>
 *     <li>{@code "blocked"} — 服务返回无版权；</li>
 *     <li>{@code "error"} — 检查本身失败（网络/HTTP）；记录下来以免无限重试，
 *         但展示时仍按普通歌曲处理。</li>
 * </ul>
 *
 * <p>写入有节流：{@link #flushIfDirty()} 最多每隔几秒持久化一次。</p>
 */
public final class PlayableCache {
    public static final String OK = "ok";
    public static final String BLOCKED = "blocked";
    public static final String ERROR = "error";

    private static final Gson GSON = new Gson();
    private static final Type RAW_TYPE = new TypeToken<Map<String, Object>>() {
    }.getType();
    private static final long FLUSH_INTERVAL_MS = 5000;

    private static Map<String, String> status = new ConcurrentHashMap<>();
    private static boolean loaded;
    private static volatile boolean dirty;
    private static long lastFlush;

    private PlayableCache() {
    }

    /** 已知结果返回 TRUE/FALSE；未知或检查出错时返回 {@code null}。 */
    public static Boolean get(String mid) {
        ensureLoaded();
        String value = status.get(mid);
        if (OK.equals(value)) {
            return Boolean.TRUE;
        }
        if (BLOCKED.equals(value)) {
            return Boolean.FALSE;
        }
        return null;
    }

    /** 此歌曲是否已经检查过（包括检查出错的记录）。 */
    public static boolean isChecked(String mid) {
        ensureLoaded();
        return status.containsKey(mid);
    }

    public static void put(String mid, boolean playable) {
        putValue(mid, playable ? OK : BLOCKED);
    }

    /** 标记一次失败的检查（不重试，但不要把歌曲置灰）。 */
    public static void putError(String mid) {
        putValue(mid, ERROR);
    }

    private static void putValue(String mid, String value) {
        if (mid == null || mid.isEmpty()) {
            return;
        }
        ensureLoaded();
        status.put(mid, value);
        dirty = true;
    }

    /** 持久化待写入的改动（有节流）。 */
    public static void flushIfDirty() {
        if (!dirty) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastFlush < FLUSH_INTERVAL_MS) {
            return;
        }
        lastFlush = now;
        dirty = false;
        save();
    }

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            Path file = file();
            if (!Files.isRegularFile(file)) {
                return;
            }
            String json = LocalCrypto.readPrivate(file, "playable");
            if (json == null || json.isBlank()) {
                return;
            }
            Map<String, Object> raw = GSON.fromJson(json, RAW_TYPE);
            if (raw == null) {
                return;
            }
            Map<String, String> parsed = new ConcurrentHashMap<>();
            for (Map.Entry<String, Object> entry : raw.entrySet()) {
                Object value = entry.getValue();
                if (value instanceof Boolean playable) {
                    // 旧格式：纯布尔值。
                    parsed.put(entry.getKey(), playable ? OK : BLOCKED);
                } else if (value instanceof String text) {
                    parsed.put(entry.getKey(), text);
                }
            }
            status = parsed;
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to read playable cache", e);
        }
    }

    private static void save() {
        try {
            MusicCache.ensureDirs();
            if (!LocalCrypto.writePrivate(file(), GSON.toJson(status), "playable")) {
                NanaMusicPlayer.LOGGER.warn("[music] failed to encrypt playable cache");
            }
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to write playable cache", e);
        }
    }

    private static Path file() {
        // v2：v1 缓存曾由会把临时探测失败（超时 / 429）写成 "blocked" 的版本产生，
        // 导致可播放歌曲被置灰。改用新文件可一次性丢弃这些错误条目，
        // 而不必一直保留它们。
        return MusicCache.metaDir().resolve("playable-v2.json");
    }
}

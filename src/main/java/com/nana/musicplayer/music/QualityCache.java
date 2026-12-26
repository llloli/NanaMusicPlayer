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
 * 持久化保存歌曲 mid → 实际可用音质的映射（{@code meta/quality.json}），
 * 使没有 FLAC/HQ 的歌曲不会每次播放都重试不可用的音质。
 */
public final class QualityCache {
    private static final Gson GSON = new Gson();
    private static final Type TYPE = new TypeToken<Map<String, String>>() {
    }.getType();
    private static final long FLUSH_INTERVAL_MS = 5000;

    private static Map<String, String> data = new ConcurrentHashMap<>();
    private static boolean loaded;
    private static volatile boolean dirty;
    private static long lastFlush;

    private QualityCache() {
    }

    /** 返回可用音质类型（128 / 320 / flac）；未知时返回 null。 */
    public static String get(String mid) {
        ensureLoaded();
        return data.get(mid);
    }

    public static void put(String mid, String type) {
        if (mid == null || mid.isEmpty() || type == null) {
            return;
        }
        ensureLoaded();
        data.put(mid, type);
        dirty = true;
    }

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
            String json = LocalCrypto.readPrivate(file, "quality");
            if (json == null || json.isBlank()) {
                return;
            }
            Map<String, String> read = GSON.fromJson(json, TYPE);
            if (read != null) {
                data = new ConcurrentHashMap<>(read);
            }
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to read quality cache", e);
        }
    }

    private static void save() {
        try {
            MusicCache.ensureDirs();
            if (!LocalCrypto.writePrivate(file(), GSON.toJson(data), "quality")) {
                NanaMusicPlayer.LOGGER.warn("[music] failed to encrypt quality cache");
            }
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to write quality cache", e);
        }
    }

    private static Path file() {
        return MusicCache.metaDir().resolve("quality.json");
    }
}

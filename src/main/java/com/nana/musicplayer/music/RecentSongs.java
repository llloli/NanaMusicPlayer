package com.nana.musicplayer.music;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.nana.musicplayer.NanaMusicPlayer;

import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 持久化的“最近播放”列表，加密保存为
 * {@code nanamusicplayer/cache/meta/recent.json}。
 *
 * <p>歌曲实际开始播放时记录；最新的在前，按 mid 去重。列表上限主要按<em>时间</em>而非固定条数控制：
 * 写入时丢弃超过 {@link #RETENTION_DAYS} 天的条目，并另设较大的硬上限作为兜底。
 * 作为内置歌单展示，不依赖 QQ 账号。</p>
 */
public final class RecentSongs {
    public static final String PLAYLIST_ID = "__recent__";
    public static final String PLAYLIST_NAME = "最近播放";
    private static final String CONTEXT = "recent";

    /** 超过此天数的条目会被自动清理。 */
    private static final int RETENTION_DAYS = 90;
    /** 安全上限，防止历史记录过大导致 JSON 无限增长。 */
    private static final int MAX_SONGS = 2000;

    private static final long RETENTION_MS = RETENTION_DAYS * 24L * 60L * 60L * 1000L;

    private static final Gson GSON = new Gson();
    private static final Type ENTRY_TYPE = new TypeToken<List<Entry>>() {
    }.getType();
    private static final Type LEGACY_TYPE = new TypeToken<List<SongInfo>>() {
    }.getType();

    /** 一条播放记录：歌曲及其播放时间（epoch 毫秒）。 */
    private static final class Entry {
        SongInfo song;
        long playedAt;
    }

    private static List<Entry> entries = new ArrayList<>();
    private static boolean loaded;

    private RecentSongs() {
    }

    /** 返回已记录的歌曲（最新的在前）。 */
    public static synchronized List<SongInfo> songs() {
        load();
        List<SongInfo> result = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            if (entry != null && entry.song != null) {
                result.add(entry.song);
            }
        }
        return List.copyOf(result);
    }

    /** 记录一首播放过的歌曲（移到最前并去重）。 */
    public static synchronized void add(SongInfo song) {
        if (song == null || song.mid() == null || song.mid().isEmpty()) {
            return;
        }
        load();
        entries.removeIf(existing -> existing == null || existing.song == null
                || existing.song.mid().equals(song.mid()));
        Entry entry = new Entry();
        entry.song = song;
        entry.playedAt = System.currentTimeMillis();
        entries.add(0, entry);
        prune();
        save();
    }

    /** 清空内存中的副本（保留磁盘文件）。 */
    public static synchronized void clearMemory() {
        entries = new ArrayList<>();
        loaded = false;
    }

    /** 丢弃过期条目并执行安全上限。 */
    private static void prune() {
        long cutoff = System.currentTimeMillis() - RETENTION_MS;
        entries.removeIf(entry -> entry == null || entry.song == null || entry.playedAt < cutoff);
        while (entries.size() > MAX_SONGS) {
            entries.remove(entries.size() - 1);
        }
    }

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            Path file = file();
            if (!Files.isRegularFile(file)) {
                return;
            }
            String text = LocalCrypto.readPrivate(file, CONTEXT);
            if (text == null || text.isBlank()) {
                return;
            }
            List<Entry> read = GSON.fromJson(text, ENTRY_TYPE);
            boolean hasEntries = read != null && read.stream()
                    .anyMatch(entry -> entry != null && entry.song != null);
            if (hasEntries) {
                entries = new ArrayList<>(read);
                prune();
                return;
            }
            // 旧文件保存的是不带时间戳的纯 SongInfo 数组：原样保留
            // （视为“刚刚播放”），避免升级后丢失历史记录。
            List<SongInfo> legacy = GSON.fromJson(text, LEGACY_TYPE);
            if (legacy != null) {
                long now = System.currentTimeMillis();
                entries = new ArrayList<>(legacy.size());
                for (SongInfo song : legacy) {
                    if (song == null) {
                        continue;
                    }
                    Entry entry = new Entry();
                    entry.song = song;
                    entry.playedAt = now;
                    entries.add(entry);
                }
                prune();
            }
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to read recent songs", e);
        }
    }

    private static void save() {
        try {
            MusicCache.ensureDirs();
            if (!LocalCrypto.writePrivate(file(), GSON.toJson(entries), CONTEXT)) {
                NanaMusicPlayer.LOGGER.warn("[music] failed to encrypt recent songs");
            }
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to write recent songs", e);
        }
    }

    private static Path file() {
        return MusicCache.metaDir().resolve("recent.json");
    }
}

package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.reactive.Signal;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.Chart;
import net.minecraft.client.Minecraft;

/** 缓存设置页：容量上限、按类别清理以及实时大小读数。 */
final class CacheSettings {
    private static final Signal<String> LIMIT = Signal.of("1G");
    private static final Signal<Boolean> CLEAR_SONGS = Signal.of(true);
    private static final Signal<Boolean> CLEAR_COVERS = Signal.of(true);
    private static final Signal<Boolean> CLEAR_LYRICS = Signal.of(true);
    private static Chart chart;

    private CacheSettings() {
    }

    /** 窗口重建后旧图表随旧根节点释放，下一次打开缓存页时重新创建。 */
    static void reset() {
        chart = null;
    }

    /** 创建三项缓存的圆环占比图，并绑定到缓存设置页预留的宿主元素。 */
    private static void ensureChart() {
        if (chart != null) {
            return;
        }
        var host = PlayerWindow.find("cache-chart-host");
        if (host == null) {
            return;
        }
        chart = new Chart(Chart.Kind.DONUT)
                .labels("歌曲", "封面", "歌词")
                .series("缓存", 0, 0f, 0f, 0f)
                .legend(false)
                .unit("%");
        chart.style(b -> b.set(Styles.TEXT_COLOR, 0xFF000000));
        chart.width(Dim.FILL).height(Dim.FILL);
        host.addChild(chart);
    }

    /** 把三类缓存换算成百分比并推给 Chart；总容量为 0 时保持空图。 */
    private static void updateChart(long songs, long covers, long lyrics) {
        ensureChart();
        if (chart == null) {
            return;
        }
        double total = (double) songs + (double) covers + (double) lyrics;
        if (total <= 0.0) {
            chart.values(0, 0f, 0f, 0f);
            return;
        }
        float songPct = (float) (songs * 100.0 / total);
        float coverPct = (float) (covers * 100.0 / total);
        float lyricPct = Math.max(0f, 100f - songPct - coverPct);
        chart.values(0, songPct, coverPct, lyricPct);
    }

    static Signal<String> limit() {
        return LIMIT;
    }

    static Signal<Boolean> clearSongs() {
        return CLEAR_SONGS;
    }

    static Signal<Boolean> clearCovers() {
        return CLEAR_COVERS;
    }

    static Signal<Boolean> clearLyrics() {
        return CLEAR_LYRICS;
    }

    /** 把配置中的容量上限同步到下拉框，并刷新各项大小。 */
    static void refresh() {
        LIMIT.set(com.nana.musicplayer.config.MusicPlayerConfig.cacheLimit());
        refreshSize();
    }

    /** 下拉框回调：保存选择的缓存上限。 */
    static void onCacheLimitChanged() {
        String value = LIMIT.peek() == null ? "1G" : LIMIT.peek();
        com.nana.musicplayer.config.MusicPlayerConfig.setCacheLimit(value);
        refreshSize();
    }

    /** 清理勾选的缓存类别，并报告释放了多少空间。 */
    static void clear() {
        boolean songs = CLEAR_SONGS.peek();
        boolean covers = CLEAR_COVERS.peek();
        boolean lyrics = CLEAR_LYRICS.peek();
        if (!songs && !covers && !lyrics) {
            Toast.show("请先勾选要清理的项目");
            return;
        }
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            long freed = 0L;
            try {
                if (songs) {
                    freed += clearDir(com.nana.musicplayer.music.MusicCache.cacheDir(), null);
                }
                if (covers) {
                    freed += clearDir(com.nana.musicplayer.music.MusicCache.coversDir(), null);
                }
                if (lyrics) {
                    freed += clearDir(com.nana.musicplayer.music.MusicCache.lyricsDir(), null);
                }
            } catch (Exception ignored) {
                // 尽力而为，忽略失败
            }
            return freed;
        }).thenAccept(freed -> Minecraft.getInstance().execute(() -> {
            if (covers) {
                CoverLoader.clearCache();
            }
            if (lyrics) {
                com.nana.musicplayer.music.LyricManager.clearCache();
            }
            if (songs) {
                com.nana.musicplayer.music.MusicLibrary.get().clearCaches();
                // 歌曲缓存被清空：立即刷新“已缓存”标记。
                com.nana.musicplayer.music.SongCacheIndex.invalidate();
            }
            Toast.show(freed > 0L ? "已释放 " + formatSize(freed) : "没有可清理的内容");
            refreshSize();
        }));
    }

    /** 删除 {@code dir} 下的文件并返回释放的字节数。 */
    private static long clearDir(java.nio.file.Path dir, java.util.function.Predicate<java.nio.file.Path> filter) {
        long size = com.nana.musicplayer.music.MusicCache.dirSize(dir, filter);
        com.nana.musicplayer.music.MusicCache.clearDir(dir, filter);
        return size;
    }

    static void refreshSize() {
        ensureChart();
        PlayerWindow.setText("settings-cache-songs", "计算中…");
        PlayerWindow.setText("settings-cache-covers", "计算中…");
        PlayerWindow.setText("settings-cache-lyrics", "计算中…");
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            long songs = com.nana.musicplayer.music.MusicCache.dirSize(
                    com.nana.musicplayer.music.MusicCache.cacheDir(), null);
            long covers = com.nana.musicplayer.music.MusicCache.dirSize(
                    com.nana.musicplayer.music.MusicCache.coversDir(), null);
            long lyrics = com.nana.musicplayer.music.MusicCache.dirSize(
                    com.nana.musicplayer.music.MusicCache.lyricsDir(), null);
            return new long[]{songs, covers, lyrics};
        }).thenAccept(sizes -> Minecraft.getInstance().execute(() -> {
            PlayerWindow.setText("settings-cache-songs", formatSize(sizes[0]));
            PlayerWindow.setText("settings-cache-covers", formatSize(sizes[1]));
            PlayerWindow.setText("settings-cache-lyrics", formatSize(sizes[2]));
            updateChart(sizes[0], sizes[1], sizes[2]);
        }));
    }

    static String formatSize(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format("%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format("%.1f MB", mb);
        }
        return String.format("%.2f GB", mb / 1024.0);
    }
}

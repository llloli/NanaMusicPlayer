package com.nana.musicplayer.music;

import com.nana.musicplayer.NanaMusicPlayer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 播放相关事件的内存环形缓冲区，用于诊断“歌曲突然停止播放”的情况
 * （限流、104009、匿名兜底、音质回退等）。
 *
 * <p>每个事件还会以 {@code [music][diag] ...} 写入日志，
 * 因此即使游戏已关闭，也能从 {@code run/logs/latest.log} 中提取诊断记录。</p>
 */
public final class PlaybackDiagnostics {

    /** 一条事件记录：时间、阶段、歌曲、结果及附加详情。 */
    public record Event(long timeMs, String stage, String mid, String result, String detail) {
    }

    private static final int MAX_EVENTS = 40;
    private static final Deque<Event> EVENTS = new ArrayDeque<>(MAX_EVENTS);

    private PlaybackDiagnostics() {
    }

    /** 记录一条事件（线程安全）。 */
    public static synchronized void record(String stage, String mid, String result, String detail) {
        String safeMid = mid == null ? "" : mid;
        String safeDetail = detail == null ? "" : detail;
        EVENTS.addFirst(new Event(System.currentTimeMillis(), stage, safeMid, result, safeDetail));
        while (EVENTS.size() > MAX_EVENTS) {
            EVENTS.removeLast();
        }
        NanaMusicPlayer.LOGGER.info("[music][diag] {} mid={} {} {}",
                stage, safeMid, result, safeDetail);
    }

    /** 最近的事件，最新的在前。 */
    public static synchronized List<Event> recent(int limit) {
        return new ArrayList<>(EVENTS).subList(0, Math.min(limit, EVENTS.size()));
    }

    /** 最近事件的易读摘要，每行一条。 */
    public static synchronized String summary(int limit) {
        List<Event> events = recent(limit);
        if (events.isEmpty()) {
            return "（暂无记录）";
        }
        StringBuilder builder = new StringBuilder();
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("HH:mm:ss");
        for (Event event : events) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(format.format(new java.util.Date(event.timeMs())))
                    .append(' ').append(event.stage())
                    .append(' ').append(event.result());
            if (!event.detail().isBlank()) {
                builder.append(" · ").append(event.detail());
            }
        }
        return builder.toString();
    }

    public static synchronized void clear() {
        EVENTS.clear();
    }
}

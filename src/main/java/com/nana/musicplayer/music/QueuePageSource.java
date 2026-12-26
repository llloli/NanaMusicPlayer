package com.nana.musicplayer.music;

/**
 * 可逐页续载的远程队列的元数据。
 *
 * <p>{@code sourceId} 为远程歌单 disstid、专辑 mid 或歌手 mid；
 * {@code sortOrder} 记录队列开始加载时使用的排序（1 = 最热，0 = 最新）。
 * 歌单和专辑目前没有排序切换，固定使用 0。</p>
 */
public record QueuePageSource(Kind kind, String sourceId, int sortOrder,
                              int pageSize, int nextPage, boolean exhausted) {
    public enum Kind {
        PLAYLIST,
        ALBUM,
        SINGER
    }

    public QueuePageSource {
        sourceId = sourceId == null ? "" : sourceId;
        sortOrder = sortOrder == 0 ? 0 : 1;
        pageSize = Math.max(1, pageSize);
        nextPage = Math.max(1, nextPage);
    }

    /** 本轮分页成功后的下一个待请求页；没有更多时标记 exhausted。 */
    public QueuePageSource advance(boolean nowExhausted) {
        return new QueuePageSource(kind, sourceId, sortOrder, pageSize, nextPage + 1,
                nowExhausted);
    }
}

package com.nana.musicplayer.music;

import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.config.MusicPlayerConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 管理当前播放队列以及上一首/下一首逻辑。
 *
 * <ul>
 *     <li><b>sequence</b>：按列表顺序播放，到末尾后回绕；</li>
 *     <li><b>shuffle</b>：播放列表的乱序副本，到末尾后回绕；</li>
 *     <li><b>repeat_one</b>：歌曲自然结束时重播当前曲；手动上一首/下一首仍会在列表中移动。</li>
 * </ul>
 *
 * <p>房间同步：非房主队员使用房间歌曲队列且不自动续播，切歌由房间逻辑驱动；
 * 进入房间时保存本地队列，离开时恢复；升为房主时直接接管当前队列。
 * 单曲播放使用 {@code override}，不修改队列；手动上一首/下一首会恢复原队列。</p>
 */
public final class PlaybackController {
    private final MusicLibrary library;

    private String playlistId;
    /** 当前队列的来源显示名（歌单名、专辑名、发现、房间歌曲等）。 */
    private volatile String queueSourceName = "";
    /** 远程分页来源：只有搜索歌单 / 专辑 / 歌手队列需要继续翻页。 */
    private volatile QueuePageSource queuePageSource;
    private final Object queuePageLock = new Object();
    private boolean queuePageLoading;
    private long queuePageRetryAt;
    private final java.util.concurrent.atomic.AtomicLong queuePageEpoch =
            new java.util.concurrent.atomic.AtomicLong();
    /** 队列末尾还剩几首时开始预取下一页。 */
    private static final int QUEUE_PAGE_PREFETCH_REMAINING = 3;
    private List<SongInfo> songs = List.of();
    private List<Integer> order = List.of();
    private int position = -1;
    private String mode = "sequence";
    /** 队列之外播放的单曲（例如来自搜索）；{@code next()} 会恢复原队列。 */
    private SongInfo override;
    /** 当前 override 来自房间同步；用于在单曲结束后恢复房主自己的原队列。 */
    private boolean remoteOverride;
    /** 最近一次实际开始播放的曲目；用于 UI 校验、封面取色变化。 */
    private volatile SongInfo startedSong;
    /** 最近一次成功播放时的队列状态；手动选歌失败时用于回到上一首正常播放的歌曲。 */
    private int lastSuccessPosition = -1;
    private SongInfo lastSuccessOverride;
    private boolean lastSuccessRemoteOverride;
    /** 每次真正开始播放递增；房间广播用它区分“同一首歌重新播放”和同一播放的重复回调。 */
    private final java.util.concurrent.atomic.AtomicLong playbackGeneration =
            new java.util.concurrent.atomic.AtomicLong();
    /** 连续播放失败次数；连续几次后停止自动跳过，避免死循环。 */
    private int consecutiveFailures;
    /** 队列内容变化计数：队列页只在变化时刷新列表。 */
    private volatile int queueVersion;
    /** 队员进房前的本地播放队列；离开房间时恢复。 */
    private QueueSnapshot localBeforeRoom;
    /** true 表示当前是非房主队员，在房间内使用房间歌曲队列且不自动切歌。 */
    private boolean roomListener;

    private record QueueSnapshot(String playlistId, String queueSourceName,
                                 QueuePageSource queuePageSource,
                                 List<SongInfo> songs, List<Integer> order,
                                 int position, SongInfo override, String mode) {
    }

    public PlaybackController(MusicLibrary library) {
        this.library = library;
    }

    /** 用一组歌曲设置当前队列（点击歌单/专辑/歌手列表行时调用）。 */
    public void setQueue(String playlistId, List<SongInfo> songs) {
        setQueue(playlistId, "", songs);
    }

    /** 设置队列并同时记录来源显示名，供队列页标题显示。 */
    public void setQueue(String playlistId, String sourceName, List<SongInfo> songs) {
        clearQueuePageSource();
        this.playlistId = playlistId;
        this.queueSourceName = sourceName == null ? "" : sourceName;
        this.songs = List.copyOf(songs);
        this.mode = MusicPlayerConfig.playMode();
        rebuildOrder(0);
        queueVersion++;
    }

    /** 配置中的播放模式发生变化时刷新播放顺序。 */
    public void syncMode() {
        String configured = MusicPlayerConfig.playMode();
        if (!configured.equals(mode)) {
            mode = configured;
            // 保持当前正在播放的歌曲（这里是歌曲索引，不是队列位置索引）。
            rebuildOrder(currentIndex());
        }
    }

    private void rebuildOrder(int keepSongIndex) {
        int currentSong = keepSongIndex >= 0 && keepSongIndex < songs.size() ? keepSongIndex : 0;
        if ("shuffle".equals(mode)) {
            List<Integer> indices = new ArrayList<>();
            for (int i = 0; i < songs.size(); i++) {
                indices.add(i);
            }
            Collections.shuffle(indices, java.util.concurrent.ThreadLocalRandom.current());
            if (songs.isEmpty()) {
                order = List.of();
                position = -1;
                return;
            }
            // 重新洗牌后，把当前歌曲放在第一个播放的位置。
            int at = indices.indexOf(currentSong);
            if (at > 0) {
                Collections.swap(indices, 0, at);
            }
            order = indices;
            position = 0;
        } else {
            List<Integer> indices = new ArrayList<>();
            for (int i = 0; i < songs.size(); i++) {
                indices.add(i);
            }
            order = indices;
            position = songs.isEmpty() ? -1 : currentSong;
        }
    }

    /** 替换队列内容，同时保持当前播放歌曲处于选中位置。 */
    public void syncQueue(String playlistId, List<SongInfo> songs) {
        syncQueue(playlistId, null, songs);
    }

    /** 刷新队列内容；sourceName 为 null 时保留当前来源名。 */
    public void syncQueue(String playlistId, String sourceName, List<SongInfo> songs) {
        clearQueuePageSource();
        SongInfo current = currentSong();
        boolean hadOverride = override != null;
        int previousPosition = position;
        this.playlistId = playlistId;
        if (sourceName != null) {
            this.queueSourceName = sourceName;
        }
        this.songs = List.copyOf(songs == null ? List.of() : songs);
        List<Integer> rebuilt = new ArrayList<>(this.songs.size());
        for (int i = 0; i < this.songs.size(); i++) {
            rebuilt.add(i);
        }
        if ("shuffle".equals(mode)) {
            Collections.shuffle(rebuilt);
        }
        this.order = rebuilt;
        int found = -1;
        if (current != null) {
            for (int i = 0; i < this.songs.size(); i++) {
                if (this.songs.get(i).mid().equals(current.mid())) {
                    found = i;
                    break;
                }
            }
        }
        if (hadOverride) {
            // 队列内容刷新不改变单曲 override 期间保存的原队列位置。
            this.position = previousPosition;
        } else {
            this.position = found < 0 ? -1 : this.order.indexOf(found);
        }
        queueVersion++;
    }

    /**
     * 非房主队员进入房间：保存本地队列与当前播放项，停掉本地播放，切换到房间歌曲队列。
     * 房间内不自动续播；切歌由房间逻辑驱动，离开时恢复进房前的队列。
     */
    public void enterRoomListener(List<SongInfo> roomSongs) {
        if (roomListener) {
            syncRoomQueue(roomSongs);
            return;
        }
        if (localBeforeRoom == null) {
            localBeforeRoom = new QueueSnapshot(playlistId, queueSourceName, queuePageSource,
                    List.copyOf(songs), List.copyOf(order), position, override, mode);
        }
        roomListener = true;
        library.cancelPendingPlayback();
        library.player().stop();
        playlistId = "__room__";
        queueSourceName = "房间歌曲";
        setIdentityRoomSongs(roomSongs);
        position = -1;
        override = null;
        remoteOverride = false;
        autoAdvance = false;
        queueVersion++;
    }

    /** 房间歌曲列表更新时，仅更新队员使用的房间队列（保持当前远端歌曲）。 */
    public void syncRoomQueue(List<SongInfo> roomSongs) {
        if (!roomListener) {
            return;
        }
        SongInfo current = currentSong();
        boolean hadOverride = override != null;
        SongInfo currentOverride = override;
        setIdentityRoomSongs(roomSongs);
        if (hadOverride) {
            override = currentOverride;
            // 单曲播放不改变原队列位置；保留 position，结束后按原队列继续。
        } else {
            override = null;
            position = current == null ? -1 : indexOfMid(current.mid());
        }
        queueVersion++;
    }

    /** 离开房间：恢复进房前保存的本地队列。不会自动恢复音频，玩家可再按播放继续。 */
    public void leaveRoomListener() {
        if (!roomListener) {
            return;
        }
        roomListener = false;
        library.cancelPendingPlayback();
        library.player().stop();
        QueueSnapshot snapshot = localBeforeRoom;
        localBeforeRoom = null;
        if (snapshot != null) {
            playlistId = snapshot.playlistId();
            queueSourceName = snapshot.queueSourceName() == null ? "" : snapshot.queueSourceName();
            songs = snapshot.songs();
            order = snapshot.order();
            position = snapshot.position();
            override = snapshot.override();
            remoteOverride = false;
            mode = snapshot.mode();
            restoreQueuePageSource(snapshot.queuePageSource());
            queueVersion++;
        }
        autoAdvance = false;
    }

    public boolean isRoomListener() {
        return roomListener;
    }

    /**
     * 队员升为房主：直接接管当前队列和正在播放的歌曲，不切回进房前的本地队列。
     * 当前歌曲若来自远端，仍保留 remoteOverride，结束后会继续新房主自己的队列。
     */
    public void promoteToRoomHost() {
        if (!roomListener) {
            return;
        }
        roomListener = false;
        queueVersion++;
    }

    private void setIdentityRoomSongs(List<SongInfo> roomSongs) {
        songs = List.copyOf(roomSongs == null ? List.of() : roomSongs);
        List<Integer> indices = new ArrayList<>(songs.size());
        for (int i = 0; i < songs.size(); i++) {
            indices.add(i);
        }
        order = indices;
        playlistId = "__room__";
        queueSourceName = "房间歌曲";
        clearQueuePageSource();
    }

    private int indexOfMid(String mid) {
        if (mid == null) {
            return -1;
        }
        for (int i = 0; i < songs.size(); i++) {
            if (mid.equals(songs.get(i).mid())) {
                return i;
            }
        }
        return -1;
    }

    /** 让播放器显示房间指令要求播放的歌曲。 */
    public void adoptRemote(SongInfo song) {
        this.override = song;
        this.remoteOverride = song != null;
        // 远端单曲只是临时播放，不改变原队列位置；结束后房主按原队列继续。
    }

    /** 播放一首不修改队列的单曲（例如房间队员的临时点歌）；上一首/下一首会恢复原队列。 */
    public void playSingle(SongInfo song) {
        autoAdvance = false;
        if (song == null) {
            return;
        }
        override = song;
        remoteOverride = false;
        library.playSongInternal(song);
    }

    /** 在没有队列下标可播时（例如单曲 override），重新播放当前歌曲。 */
    public void resumeCurrent() {
        SongInfo current = currentSong();
        if (current == null) {
            return;
        }
        remoteOverride = false;
        autoAdvance = false;
        library.playSongInternal(current);
        maybePrefetchQueue();
    }

    /** 播放队列中指定原始下标处的歌曲。 */
    public void playAt(int songIndex) {
        autoAdvance = false;
        if (songIndex < 0 || songIndex >= songs.size()) {
            return;
        }
        position = order.indexOf(songIndex);
        if (position < 0) {
            position = 0;
        }
        override = null;
        remoteOverride = false;
        SongInfo song = songs.get(songIndex);
        library.playSongInternal(song);
        maybePrefetchQueue();
    }

    /**
     * 把歌曲插到当前播放项之后（原始队列和实际播放顺序都紧跟当前项）。
     * 当前播放项不在队列中或队列为空时退化为追加到队尾。
     *
     * @param playNow true 立即播放插入的歌曲；false 只入队，不打断当前播放
     * @return 歌曲在原始队列中的下标
     */
    public int insertAfterCurrent(SongInfo song, boolean playNow) {
        if (song == null) {
            return -1;
        }
        // 播放队列按歌曲 mid 去重：已经在队列里的歌不再插入；playNow 时直接切到原队列项播放。
        int existingRaw = queueIndexOf(song.mid());
        if (existingRaw >= 0) {
            if (playNow) {
                playAt(existingRaw);
            }
            return existingRaw;
        }
        int insertRaw;
        int insertOrderPos;
        if (!songs.isEmpty() && position >= 0 && position < order.size()) {
            // 单曲 override 期间 position 仍指向底下的原队列位置；插到它后面，
            // override 结束后下一步就会播放新插入的歌，而不是等到队尾。
            int currentRaw = order.get(position);
            insertRaw = currentRaw + 1;
            insertOrderPos = position + 1;
        } else if (songs.isEmpty()) {
            insertRaw = 0;
            insertOrderPos = 0;
            mode = MusicPlayerConfig.playMode();
        } else {
            // 当前没有可参照的队列位置：追加到队尾。
            insertRaw = songs.size();
            insertOrderPos = order.size();
        }

        List<SongInfo> nextSongs = new ArrayList<>(songs);
        nextSongs.add(insertRaw, song);
        List<Integer> nextOrder = new ArrayList<>(order.size() + 1);
        for (int i = 0; i < order.size(); i++) {
            if (i == insertOrderPos) {
                nextOrder.add(insertRaw);
            }
            int raw = order.get(i);
            nextOrder.add(raw >= insertRaw ? raw + 1 : raw);
        }
        if (insertOrderPos >= order.size()) {
            nextOrder.add(insertRaw);
        }
        songs = List.copyOf(nextSongs);
        order = List.copyOf(nextOrder);
        queueVersion++;

        if (playNow) {
            position = insertOrderPos;
            override = null;
            remoteOverride = false;
            autoAdvance = false;
            library.playSongInternal(song);
        }
        return insertRaw;
    }

    /** 当前播放队列（不含单曲 override）是否已包含该歌曲。 */
    public boolean queueContains(String mid) {
        return queueIndexOf(mid) >= 0;
    }

    /**
     * 把队列中已有的歌曲移动到当前播放项之后。
     * 若它已经在下一首的位置，或它就是当前正在播放的歌曲，则不改变队列。
     *
     * @return true 表示确实移动了队列项
     */
    public boolean moveAfterCurrent(String mid) {
        int existingRaw = queueIndexOf(mid);
        if (existingRaw < 0 || songs.isEmpty() || position < 0 || position >= order.size()) {
            return false;
        }
        int currentRaw = order.get(position);
        SongInfo current = currentSong();
        if (current != null && mid.equals(current.mid())) {
            // 当前正在播放的歌不能在队列里移动到自己的后面。
            return false;
        }
        SongInfo nextSong = peekNext();
        if (nextSong != null && mid.equals(nextSong.mid())) {
            return false;
        }
        if (existingRaw == currentRaw) {
            // 单曲 override 期间，position 仍指向底层队列项；它虽然不是当前播放的
            // override 歌曲，但仍作为插入锚点，不能把锚点自己往后挪。
            return false;
        }

        List<SongInfo> nextSongs = new ArrayList<>(songs);
        SongInfo movedSong = nextSongs.remove(existingRaw);
        List<Integer> nextOrder = new ArrayList<>(order.size() - 1);
        for (int raw : order) {
            if (raw == existingRaw) {
                continue;
            }
            nextOrder.add(raw > existingRaw ? raw - 1 : raw);
        }

        int mappedCurrentRaw = currentRaw > existingRaw ? currentRaw - 1 : currentRaw;
        int currentPos = nextOrder.indexOf(mappedCurrentRaw);
        if (currentPos < 0) {
            return false;
        }
        // 与 insertAfterCurrent 保持同一套锚点语义：原始队列插到当前项紧后面，
        // 播放顺序也插到当前项紧后面。
        int insertRaw = mappedCurrentRaw + 1;
        int insertOrderPos = currentPos + 1;
        nextSongs.add(insertRaw, movedSong);
        List<Integer> movedOrder = new ArrayList<>(order.size());
        for (int i = 0; i < nextOrder.size(); i++) {
            if (i == insertOrderPos) {
                movedOrder.add(insertRaw);
            }
            int raw = nextOrder.get(i);
            movedOrder.add(raw >= insertRaw ? raw + 1 : raw);
        }
        if (insertOrderPos >= nextOrder.size()) {
            movedOrder.add(insertRaw);
        }

        songs = List.copyOf(nextSongs);
        order = List.copyOf(movedOrder);
        position = currentPos;
        queueVersion++;
        return true;
    }

    private int queueIndexOf(String mid) {
        if (mid == null) {
            return -1;
        }
        for (int i = 0; i < songs.size(); i++) {
            if (mid.equals(songs.get(i).mid())) {
                return i;
            }
        }
        return -1;
    }

    /** 自动前进（下一首/自动切换）期间为 true，此时失败可以静默跳过。 */
    private volatile boolean autoAdvance;
    /** 上次切换是向后（上一首）时为 true，失败时继续向后查找。 */
    private volatile boolean backward;

    public boolean isAutoAdvance() {
        return autoAdvance;
    }

    /** 按当前模式切到下一首。 */
    public void next() {
        autoAdvance = true;
        backward = false;
        remoteOverride = false;
        if (!ensureQueue()) {
            stopPlayback();
            return;
        }
        advance(1);
    }

    /** 按当前模式切到上一首。 */
    public void previous() {
        autoAdvance = true;
        backward = true;
        remoteOverride = false;
        if (!ensureQueue()) {
            stopPlayback();
            return;
        }
        advance(-1);
    }

    /**
     * 沿队列方向找下一首可播放的歌并播放：遇到 VIP（未登录）或明确不可播放的歌直接跳过，
     * 避免切歌时卡在不能播的那一首上。
     */
    private void advance(int step) {
        for (int attempt = 0; attempt < order.size(); attempt++) {
            position = ((position + step) % order.size() + order.size()) % order.size();
            SongInfo song = songs.get(order.get(position));
            if (blocked(song)) {
                continue;
            }
            override = null;
            remoteOverride = false;
            library.playSongInternal(song);
            maybePrefetchQueue();
            return;
        }
        stopPlayback();
    }

    /** 没有 VIP 权限的 VIP 歌、或明确不可播放的歌，切歌时跳过。 */
    private boolean blocked(SongInfo song) {
        if (song == null) {
            return true;
        }
        if (song.vipOnly() && !library.isLoggedIn()) {
            return true;
        }
        return Boolean.FALSE.equals(PlayableCache.get(song.mid()));
    }

    /**
     * 确保存在可继续切换的队列。尚未播放过任何歌曲时回退到“最近播放”列表；
     * 房间成员则只使用房间队列，不回退到本地记录。
     *
     * @return 完全无可播放内容时为 false（停止播放）
     */
    private boolean ensureQueue() {
        if (roomListener) {
            return !order.isEmpty();
        }
        if (!order.isEmpty()) {
            return true;
        }
        List<SongInfo> recent = RecentSongs.songs();
        if (recent.isEmpty()) {
            return false;
        }
        clearQueuePageSource();
        songs = List.copyOf(recent);
        playlistId = RecentSongs.PLAYLIST_ID;
        queueSourceName = RecentSongs.PLAYLIST_NAME;
        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < songs.size(); i++) {
            indices.add(i);
        }
        order = indices;
        position = -1;   // 这样 next() 会从最新的一首开始播放
        mode = MusicPlayerConfig.playMode();
        queueVersion++;
        return true;
    }

    /** 供搜索详情在点击播放 / 重建队列后记录可继续翻页的远程来源。 */
    public void setQueuePageSource(QueuePageSource source) {
        synchronized (queuePageLock) {
            queuePageSource = source;
            queuePageLoading = false;
            queuePageRetryAt = 0L;
            queuePageEpoch.incrementAndGet();
        }
    }

    private void clearQueuePageSource() {
        synchronized (queuePageLock) {
            queuePageSource = null;
            queuePageLoading = false;
            queuePageRetryAt = 0L;
            queuePageEpoch.incrementAndGet();
        }
    }

    private void restoreQueuePageSource(QueuePageSource source) {
        synchronized (queuePageLock) {
            queuePageSource = source;
            queuePageLoading = false;
            queuePageRetryAt = 0L;
            queuePageEpoch.incrementAndGet();
        }
    }

    /**
     * 接近已加载队列末尾时预取远程来源的下一页并拼到队尾。
     * 队列来源已切换/进入房间后，旧请求的回调会被 epoch 丢弃。
     */
    public void maybePrefetchQueue() {
        QueuePageSource source;
        int page;
        long epoch;
        synchronized (queuePageLock) {
            source = queuePageSource;
            if (source == null || source.exhausted() || source.sourceId().isBlank()
                    || queuePageLoading || roomListener || order.isEmpty() || position < 0) {
                return;
            }
            if (order.size() - 1 - position > QUEUE_PAGE_PREFETCH_REMAINING) {
                return;
            }
            if (System.currentTimeMillis() < queuePageRetryAt) {
                return;
            }
            queuePageLoading = true;
            page = source.nextPage();
            epoch = queuePageEpoch.get();
        }
        CompletableFuture<List<SongInfo>> future;
        try {
            future = switch (source.kind()) {
                case PLAYLIST -> library.source().fetchPlaylistSongsPage(source.sourceId(), page);
                case ALBUM -> library.source().fetchAlbumSongs(source.sourceId(), page);
                case SINGER -> library.source().fetchSingerSongs(source.sourceId(), page,
                        source.sortOrder());
            };
            if (future == null) {
                throw new IllegalStateException("queue page request returned null future");
            }
        } catch (Throwable error) {
            queuePageFailed(epoch, source, page, error);
            return;
        }
        NanaMusicPlayer.LOGGER.info("[queue] prefetch {} page={} source={} sort={}",
                source.kind(), page, source.sourceId(), source.sortOrder());
        future.whenComplete((songs, error) ->
                queuePageLoaded(epoch, source, page, songs, error));
    }

    private void queuePageFailed(long epoch, QueuePageSource source, int page, Throwable error) {
        synchronized (queuePageLock) {
            if (epoch != queuePageEpoch.get() || queuePageSource != source) {
                return;
            }
            queuePageLoading = false;
            queuePageRetryAt = System.currentTimeMillis() + 5000L;
        }
        NanaMusicPlayer.LOGGER.warn("[queue] failed to fetch {} page {} from {}: {}",
                source.kind(), page, source.sourceId(), String.valueOf(error));
    }

    private void queuePageLoaded(long epoch, QueuePageSource source, int page,
                                 List<SongInfo> songs, Throwable error) {
        if (error != null) {
            queuePageFailed(epoch, source, page, error);
            return;
        }
        List<SongInfo> got = songs == null ? List.of() : List.copyOf(songs);
        synchronized (queuePageLock) {
            if (epoch != queuePageEpoch.get() || queuePageSource != source) {
                return;
            }
            queuePageLoading = false;
            queuePageRetryAt = 0L;
            boolean exhausted = got.size() < source.pageSize();
            if (!got.isEmpty()) {
                appendQueueSongsLocked(got);
            }
            queuePageSource = source.advance(exhausted);
        }
        NanaMusicPlayer.LOGGER.info("[queue] fetched {} page {} from {}: songs={} exhausted={}",
                source.kind(), page, source.sourceId(), got.size(), got.size() < source.pageSize());
    }

    /** 拼接下一页；保持当前播放位置和播放模式，新歌曲插在当前播放顺序之后。 */
    private void appendQueueSongsLocked(List<SongInfo> extra) {
        if (extra.isEmpty()) {
            return;
        }
        int base = songs.size();
        List<SongInfo> nextSongs = new ArrayList<>(songs.size() + extra.size());
        nextSongs.addAll(songs);
        nextSongs.addAll(extra);
        List<Integer> nextOrder = new ArrayList<>(order.size() + extra.size());
        nextOrder.addAll(order);
        List<Integer> extraOrder = new ArrayList<>(extra.size());
        for (int i = 0; i < extra.size(); i++) {
            extraOrder.add(base + i);
        }
        if ("shuffle".equals(mode)) {
            Collections.shuffle(extraOrder,
                    java.util.concurrent.ThreadLocalRandom.current());
        }
        nextOrder.addAll(extraOrder);
        songs = List.copyOf(nextSongs);
        order = List.copyOf(nextOrder);
        queueVersion++;
    }

    /** {@link #next()} 将会播放的曲目，不改变任何状态（用于预加载）。 */
    public SongInfo peekNext() {
        if (order.isEmpty() || position < 0) {
            return null;
        }
        if ("repeat_one".equals(MusicPlayerConfig.playMode())) {
            return currentSong();
        }
        return songs.get(order.get((position + 1) % order.size()));
    }

    /** 没有可切换到下一首时停止播放。 */
    private void stopPlayback() {
        override = null;
        library.cancelPendingPlayback();
        library.player().stop();
    }

    /** 歌曲自然播放结束（EOF）时调用。 */
    public void onTrackFinished() {
        if (roomListener) {
            // 非房主成员只跟随房间同步，不自行推进队列；房主是唯一的自动续播方。
            return;
        }
        if (remoteOverride) {
            // 其他成员点播的单曲结束：不重复该单曲，恢复房主自己的原队列行为。
            next();
            return;
        }
        if ("repeat_one".equals(MusicPlayerConfig.playMode())) {
            SongInfo current = currentSong();
            if (current != null) {
                library.playSongInternal(current);
                return;
            }
        }
        next();
    }

    /** 歌曲成功开始播放时调用。 */
    public void onPlaySuccess() {
        consecutiveFailures = 0;
        startedSong = currentSong();
        lastSuccessPosition = position;
        lastSuccessOverride = override;
        lastSuccessRemoteOverride = remoteOverride;
        playbackGeneration.incrementAndGet();
    }

    /** 最近一次成功开始播放的曲目；首次播放前为 null。 */
    public SongInfo startedSong() {
        return startedSong;
    }

    /** 每次成功开始播放都会递增，用于区分同一首歌的新一次播放。 */
    public long playbackGeneration() {
        return playbackGeneration.get();
    }

    /** 获取/下载歌曲失败时调用；手动选歌失败回到上一首，自动续播失败继续跳过。 */
    public void onPlayFailed() {
        if (roomListener) {
            return;
        }
        consecutiveFailures++;
        if (!autoAdvance) {
            restoreLastSuccessful();
            return;
        }
        if (order.isEmpty() || consecutiveFailures >= 3) {
            NanaMusicPlayer.LOGGER.warn("[music] too many consecutive playback failures, stopping auto-advance");
            restoreLastSuccessful();
            return;
        }
        if (backward) {
            previous();
        } else {
            next();
        }
    }

    /**
     * 选歌失败时恢复到最近一次成功开始播放的歌曲。
     * 如果当前队列已经切换、上一首不在队列中，则用 override 保留上一首成功歌曲，
     * 使播放栏、封面和高亮不会停留在失败曲目上。
     */
    private void restoreLastSuccessful() {
        if (startedSong == null) {
            position = -1;
            override = null;
            remoteOverride = false;
            return;
        }
        if (lastSuccessOverride != null) {
            override = lastSuccessOverride;
            remoteOverride = lastSuccessRemoteOverride;
            position = lastSuccessPosition;
            return;
        }
        int found = -1;
        if (lastSuccessPosition >= 0 && lastSuccessPosition < order.size()) {
            SongInfo candidate = songs.get(order.get(lastSuccessPosition));
            if (candidate != null && candidate.mid().equals(startedSong.mid())) {
                found = lastSuccessPosition;
            }
        }
        if (found < 0) {
            for (int i = 0; i < order.size(); i++) {
                SongInfo candidate = songs.get(order.get(i));
                if (candidate != null && candidate.mid().equals(startedSong.mid())) {
                    found = i;
                    break;
                }
            }
        }
        if (found >= 0) {
            override = null;
            remoteOverride = false;
            position = found;
            return;
        }
        // 上一首成功歌曲来自其他队列：临时用 override 显示它，避免显示失败曲目。
        override = startedSong;
        remoteOverride = false;
        position = -1;
    }

    public String currentPlaylistId() {
        return playlistId;
    }

    /** 当前队列来源显示名；可能为空（例如还没有队列）。 */
    public String currentQueueSourceName() {
        return queueSourceName == null ? "" : queueSourceName;
    }

    public SongInfo currentSong() {
        if (override != null) {
            return override;
        }
        if (position < 0 || position >= order.size()) {
            return null;
        }
        return songs.get(order.get(position));
    }

    public int currentIndex() {
        if (override != null) {
            return songs.indexOf(override);
        }
        if (position < 0 || position >= order.size()) {
            return -1;
        }
        return order.get(position);
    }

    /** 当前播放队列（按队列原始顺序）；用于“正在播放”队列页展示，修改不会影响任何真实歌单。 */
    public List<SongInfo> queue() {
        return List.copyOf(songs);
    }

    /** 队列内容变化计数。 */
    public int queueVersion() {
        return queueVersion;
    }

    /**
     * 从当前播放队列删除一首歌。只修改本次会话的队列数据，不触碰歌单或服务器。
     * 删除的若是正在播放的歌，会停止当前歌曲并立即播放队列中的下一首；没有下一首则停止播放。
     */
    public void removeFromQueue(int songIndex) {
        if (songIndex < 0 || songIndex >= songs.size()) {
            return;
        }
        boolean removingCurrent = override == null && position >= 0 && position < order.size()
                && order.get(position) == songIndex;
        int oldPosition = position;

        List<SongInfo> nextSongs = new ArrayList<>(songs);
        nextSongs.remove(songIndex);
        List<Integer> nextOrder = new ArrayList<>(order.size());
        for (int index : order) {
            if (index == songIndex) {
                continue;
            }
            nextOrder.add(index > songIndex ? index - 1 : index);
        }

        int nextPosition = position;
        if (removingCurrent) {
            int size = nextOrder.size();
            if (size == 0) {
                // 队列已经空了：当前歌被删除后没有下一首可播。
                songs = List.copyOf(nextSongs);
                order = List.of();
                position = -1;
                queueVersion++;
                stopPlayback();
                return;
            }
            // 删除当前项后，原本紧跟它的歌位于 oldPosition（末尾则回绕到 0）；
            // 先退一格，next() 的 advance(1) 就会正好落到那首歌上。
            nextPosition = Math.floorMod(oldPosition % size - 1, size);
        } else if (override == null && position >= 0 && position < order.size()) {
            int currentSongIndex = order.get(position);
            int mapped = currentSongIndex > songIndex ? currentSongIndex - 1 : currentSongIndex;
            int mappedPosition = nextOrder.indexOf(mapped);
            nextPosition = mappedPosition < 0 ? -1 : mappedPosition;
        } else if (position >= nextOrder.size()) {
            nextPosition = -1;
        }

        songs = List.copyOf(nextSongs);
        order = List.copyOf(nextOrder);
        position = nextPosition;
        queueVersion++;
        if (removingCurrent) {
            // 删除当前播放项后直接切到队列下一首；next() 会跳过不可播/VIP 歌曲。
            override = null;
            next();
        }
    }
}

package com.nana.musicplayer.client.ui;

import com.google.gson.Gson;
import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.music.LocalCrypto;
import com.nana.musicplayer.music.MusicCache;
import com.nana.musicplayer.music.SongInfo;
import io.github.ssbaxys.lumina.reactive.Signal;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 消息收件箱：内存列表 + 本地加密持久化。服务端通知、歌曲分享等来源调用对应
 * {@code addXxx} 方法，播放器里的「通知」页读取 {@link #messages()}；
 * {@link #hasNew()} 控制消息按钮的新消息图标，{@link #unreadCount()} 和
 * {@link #tooltipText()} 用于按钮的未读数量提示。
 *
 * <p>消息与未读状态写入 {@code cache/meta/messages.json}，经 {@link LocalCrypto}
 * 加密。消息只保存在本机，重启后仍然存在；清空时删除磁盘文件。</p>
 *
 * <p>消息分三种：普通文本（默认折叠）、歌曲分享、房间请求。旧版只有
 * {@code text}/{@code receivedAt} 的文件在读取时自动迁移为带标题的普通文本消息。</p>
 */
public final class MessageCenter {

    public enum Kind {
        TEXT, SONG, ROOM_REQUEST
    }

    public enum Decision {
        PENDING, ACCEPTED, DECLINED, INVALID
    }

    /** 房间请求消息的具体类型；旧数据没有该字段时按普通房间请求处理。 */
    public static final String REQUEST_INVITE = "invite";
    public static final String REQUEST_SONG_ADD = "song_add";
    public static final String REQUEST_SONG_REMOVE = "song_remove";
    public static final String REQUEST_JOIN = "join";

    /**
     * 一条消息。{@code text} 在文本消息里是正文、在歌曲分享里是分享信息、在房间请求里是详情。
     * {@code receivedAt} 为毫秒时间戳，用于列表中的相对时间。
     */
    public record Message(String id, Kind kind, String title, String text, String coverUrl,
                          String songTitle, String artist, String songMid, String songAlbum,
                          int songDurationSeconds, boolean songVipOnly, long receivedAt,
                          Decision decision, String requestId, String requestType, String roomId,
                          String roomName, String requesterName, long requestExpiresAt) {
        private static final DateTimeFormatter MONTH_DAY =
                DateTimeFormatter.ofPattern("M月d日", Locale.ROOT);

        /** 标题右侧的时间：1 分钟内显示“现在”，1 小时内显示分钟，1 天内显示小时，超过 1 天只显示月日。 */
        public String timeText() {
            return timeText(System.currentTimeMillis());
        }

        public String timeText(long now) {
            long diff = Math.max(0L, now - receivedAt);
            if (diff < 60_000L) {
                return "现在";
            }
            if (diff < 3_600_000L) {
                return Math.max(1L, diff / 60_000L) + "分钟前";
            }
            if (diff < 86_400_000L) {
                return Math.max(1L, diff / 3_600_000L) + "小时前";
            }
            return MONTH_DAY.format(Instant.ofEpochMilli(receivedAt)
                    .atZone(ZoneId.systemDefault()));
        }

        Message withDecision(Decision value) {
            return new Message(id, kind, title, text, coverUrl, songTitle, artist, songMid,
                    songAlbum, songDurationSeconds, songVipOnly, receivedAt, value, requestId,
                    requestType, roomId, roomName, requesterName, requestExpiresAt);
        }

        public boolean inviteExpired(long now) {
            return REQUEST_INVITE.equals(requestType) && requestExpiresAt > 0L
                    && now >= requestExpiresAt;
        }

        /** 构造播放层使用的歌曲对象；缺少 ID 时返回空 mid，由 UI 再提示。 */
        public SongInfo songInfo() {
            return new SongInfo(
                    songMid == null ? "" : songMid,
                    songTitle == null ? "未知歌曲" : songTitle,
                    artist == null ? "未知歌手" : artist,
                    songAlbum == null ? "" : songAlbum,
                    Math.max(0, songDurationSeconds),
                    coverUrl == null ? "" : coverUrl,
                    songVipOnly);
        }
    }

    /** 持久化的 JSON 结构。 */
    private static final class State {
        List<Message> messages = new ArrayList<>();
        boolean hasNew;
        int unread;
    }

    private static final Gson GSON = new Gson();
    private static final String CONTEXT = "messages";
    private static final String FILE_NAME = "messages.json";
    private static final Signal<Boolean> HAS_NEW = Signal.of(false);
    /** 最新的消息放在最前面。 */
    private static final List<Message> MESSAGES = new ArrayList<>();
    /** 自上次打开消息页以来新增的消息数量。 */
    private static int unread;
    /** 列表/数量变化版本号，供消息页在打开时判断是否需要重建列表。 */
    private static int version;
    private static boolean loaded;

    private MessageCenter() {
    }

    public static Signal<Boolean> hasNew() {
        ensureLoaded();
        return HAS_NEW;
    }

    public static synchronized int count() {
        ensureLoaded();
        return MESSAGES.size();
    }

    /** 当前未读消息数量；打开消息页后会清零。 */
    public static synchronized int unreadCount() {
        ensureLoaded();
        return unread;
    }

    /** 「通知」按钮的悬浮文本：有未读显示数量，没有未读统一显示为空状态。 */
    public static synchronized String tooltipText() {
        ensureLoaded();
        if (unread > 0) {
            return unread + "条未读消息";
        }
        return "还没有消息呢";
    }

    public static synchronized int version() {
        ensureLoaded();
        return version;
    }

    public static synchronized List<Message> messages() {
        ensureLoaded();
        return List.copyOf(MESSAGES);
    }

    /** 兼容旧调用：一条没有自定义标题的普通文本消息。 */
    public static synchronized String add(String text) {
        return addText("通知", text);
    }

    public static synchronized String addText(String title, String text) {
        String body = normalize(text);
        if (body.isEmpty()) {
            return null;
        }
        return append(new Message(UUID.randomUUID().toString(), Kind.TEXT,
                orDefault(title, "通知"), body, null, null, null, null, null, 0, false,
                validTime(System.currentTimeMillis()), Decision.PENDING,
                null, null, null, null, null, 0L));
    }

    /** 记录一条歌曲分享消息；歌曲字段为空时使用可读的占位文本。 */
    public static synchronized String addSong(String title, String shareInfo, SongInfo song) {
        return append(new Message(UUID.randomUUID().toString(), Kind.SONG,
                orDefault(title, "歌曲分享"),
                orDefault(shareInfo, "收到一首歌曲分享"),
                song == null ? null : nullable(song.coverUrl()),
                orDefault(song == null ? null : song.title(), "未知歌曲"),
                orDefault(song == null ? null : song.artist(), "未知歌手"),
                song == null ? null : nullable(song.mid()),
                song == null ? null : nullable(song.album()),
                song == null ? 0 : Math.max(0, song.durationSeconds()),
                song != null && song.vipOnly(),
                validTime(System.currentTimeMillis()), Decision.PENDING,
                null, null, null, null, null, 0L));
    }

    /** 记录一条房间请求消息；同意/拒接按钮的状态先保存在消息本身。 */
    public static synchronized String addRoomRequest(String title, String details) {
        return append(new Message(UUID.randomUUID().toString(), Kind.ROOM_REQUEST,
                orDefault(title, "房间邀请"),
                orDefault(details, "你收到一条房间请求"),
                null, null, null, null, null, 0, false,
                validTime(System.currentTimeMillis()), Decision.PENDING,
                null, null, null, null, null, 0L));
    }

    /** 更新房间请求的同意/拒接结果；只处理当前仍为待处理的请求。 */
    public static synchronized boolean decide(String id, Decision decision) {
        if (id == null || decision == null) {
            return false;
        }
        ensureLoaded();
        for (int i = 0; i < MESSAGES.size(); i++) {
            Message message = MESSAGES.get(i);
            if (!id.equals(message.id())) {
                continue;
            }
            if (message.kind() != Kind.ROOM_REQUEST
                    || message.decision() != Decision.PENDING) {
                return false;
            }
            MESSAGES.set(i, message.withDecision(decision));
            version++;
            saveLocked();
            return true;
        }
        return false;
    }

    /** 记录一条带有效期的房间邀请；消息正文会写明邀请者、被邀请者和房间。 */
    public static synchronized String addRoomInvite(String requestId, String roomId,
                                                    String roomName, String inviterName,
                                                    String inviteeName, long expiresAt) {
        String inviter = orDefault(inviterName, "某位玩家");
        String invitee = orDefault(inviteeName, "你");
        String room = orDefault(roomName, "房间");
        String text = "玩家「" + inviter + "」邀请玩家「" + invitee + "」加入房间「" + room + "」。";
        return append(new Message(UUID.randomUUID().toString(), Kind.ROOM_REQUEST,
                "房间邀请", text, null, null, null, null, null, 0, false,
                validTime(System.currentTimeMillis()), Decision.PENDING,
                nullable(requestId), REQUEST_INVITE, nullable(roomId), nullable(roomName),
                nullable(inviterName), Math.max(0L, expiresAt)));
    }

    /** 记录一条房主审批请求：某位玩家申请加入房间。 */
    public static synchronized String addRoomJoinRequest(String requestId, String roomId,
                                                         String roomName, String requesterName) {
        String requester = orDefault(requesterName, "某位玩家");
        String room = orDefault(roomName, "房间");
        String text = "玩家「" + requester + "」申请加入房间「" + room + "」，请房主审批。";
        return append(new Message(UUID.randomUUID().toString(), Kind.ROOM_REQUEST,
                "加入房间申请", text, null, null, null, null, null, 0, false,
                validTime(System.currentTimeMillis()), Decision.PENDING,
                nullable(requestId), REQUEST_JOIN, nullable(roomId), nullable(roomName),
                nullable(requesterName), 0L));
    }

    /** 记录一条房主审批请求：某个成员希望往房间歌曲列表里添加/删除歌曲。 */
    public static synchronized String addRoomSongApproval(String requestId, String roomId,
                                                          String roomName, String requesterName,
                                                          SongInfo song) {
        return addRoomSongApproval(requestId, roomId, roomName, requesterName, song, false);
    }

    public static synchronized String addRoomSongApproval(String requestId, String roomId,
                                                          String roomName, String requesterName,
                                                          SongInfo song, boolean removal) {
        String requester = orDefault(requesterName, "某位玩家");
        String room = orDefault(roomName, "房间");
        String songTitle = orDefault(song == null ? null : song.title(), "未知歌曲");
        String action = removal ? "从房间「" + room + "」删除" : "向房间「" + room + "」添加";
        String text = "玩家「" + requester + "」申请" + action + "歌曲「"
                + songTitle + "」，请房主审批。";
        return append(new Message(UUID.randomUUID().toString(), Kind.ROOM_REQUEST,
                removal ? "删除歌曲审批" : "添加歌曲审批", text,
                song == null ? null : nullable(song.coverUrl()),
                orDefault(song == null ? null : song.title(), "未知歌曲"),
                orDefault(song == null ? null : song.artist(), "未知歌手"),
                song == null ? null : nullable(song.mid()),
                song == null ? null : nullable(song.album()),
                song == null ? 0 : Math.max(0, song.durationSeconds()),
                song != null && song.vipOnly(),
                validTime(System.currentTimeMillis()), Decision.PENDING,
                nullable(requestId), removal ? REQUEST_SONG_REMOVE : REQUEST_SONG_ADD,
                nullable(roomId), nullable(roomName), nullable(requesterName), 0L));
    }

    /** 服务端通知请求已失效：保留历史卡片，但关闭操作并显示“已失效”。 */
    public static synchronized boolean invalidateByRequest(String requestId) {
        if (requestId == null || requestId.isBlank()) {
            return false;
        }
        ensureLoaded();
        for (int i = 0; i < MESSAGES.size(); i++) {
            Message message = MESSAGES.get(i);
            if (message.kind() == Kind.ROOM_REQUEST && requestId.equals(message.requestId())
                    && message.decision() == Decision.PENDING) {
                MESSAGES.set(i, message.withDecision(Decision.INVALID));
                version++;
                saveLocked();
                return true;
            }
        }
        return false;
    }

    /** 服务端确认后，根据请求 ID 更新对应房间请求的本地状态。 */
    public static synchronized boolean decideByRequest(String requestId, Decision decision) {
        if (requestId == null || decision == null) {
            return false;
        }
        ensureLoaded();
        for (int i = 0; i < MESSAGES.size(); i++) {
            Message message = MESSAGES.get(i);
            if (!requestId.equals(message.requestId())) {
                continue;
            }
            if (message.kind() != Kind.ROOM_REQUEST
                    || message.decision() != Decision.PENDING) {
                return false;
            }
            MESSAGES.set(i, message.withDecision(decision));
            version++;
            saveLocked();
            return true;
        }
        return false;
    }

    /** 把一条已规范化的消息插入列表顶部并持久化。 */
    private static String append(Message message) {
        ensureLoaded();
        MESSAGES.add(0, message);
        version++;
        unread++;
        HAS_NEW.set(true);
        saveLocked();
        return message.id();
    }

    /** 打开消息页时调用：图标恢复普通信封，并保存已读状态。 */
    public static synchronized void markRead() {
        ensureLoaded();
        if (!HAS_NEW.peek() && unread == 0) {
            return;
        }
        HAS_NEW.set(false);
        unread = 0;
        if (!MESSAGES.isEmpty()) {
            saveLocked();
        }
    }

    /** 清空全部消息并删除本地存储。 */
    public static synchronized void clear() {
        ensureLoaded();
        MESSAGES.clear();
        version++;
        HAS_NEW.set(false);
        unread = 0;
        try {
            Files.deleteIfExists(messagesFile());
        } catch (Exception error) {
            NanaMusicPlayer.LOGGER.warn("[messages] failed to delete stored messages", error);
            // 删除失败时写入空状态覆盖旧内容，避免重启后旧消息重新出现。
            saveLocked();
        }
    }

    private static synchronized void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            String json = LocalCrypto.readPrivate(messagesFile(), CONTEXT);
            if (json == null || json.isBlank()) {
                return;
            }
            State state = GSON.fromJson(json, State.class);
            if (state == null) {
                return;
            }
            MESSAGES.clear();
            boolean migrated = false;
            if (state.messages != null) {
                for (Message message : state.messages) {
                    if (message == null) {
                        migrated = true;
                        continue;
                    }
                    String text = normalize(message.text());
                    if (text.isEmpty()) {
                        migrated = true;
                        continue;
                    }
                    Message normalized = normalizeStored(message, text);
                    migrated |= !normalized.equals(message);
                    MESSAGES.add(normalized);
                }
            }
            version++;
            int loadedUnread = 0;
            if (state.hasNew && !MESSAGES.isEmpty()) {
                // 旧版只保存 hasNew，没有未读数量；迁移时无法还原精确值，至少保留一条未读。
                loadedUnread = state.unread > 0
                        ? Math.min(state.unread, MESSAGES.size())
                        : 1;
                HAS_NEW.set(true);
            }
            if (loadedUnread != state.unread || (state.hasNew && MESSAGES.isEmpty())) {
                migrated = true;
            }
            unread = loadedUnread;
            if (migrated) {
                saveLocked();
            }
        } catch (Exception error) {
            NanaMusicPlayer.LOGGER.warn("[messages] failed to read stored messages", error);
        }
    }

    private static Message normalizeStored(Message message, String text) {
        Kind kind = message.kind() == null ? Kind.TEXT : message.kind();
        String id = orDefault(message.id(), UUID.randomUUID().toString());
        String title = orDefault(message.title(), defaultTitle(kind));
        if (kind == Kind.TEXT && "通知".equals(title)) {
            String inferred = legacyNoticeTitle(text);
            if (inferred != null) {
                title = inferred;
            }
        }
        String coverUrl = nullable(message.coverUrl());
        String songTitle = nullable(message.songTitle());
        String artist = nullable(message.artist());
        if (kind == Kind.SONG) {
            songTitle = songTitle == null ? "未知歌曲" : songTitle;
            artist = artist == null ? "未知歌手" : artist;
        }
        String songMid = nullable(message.songMid());
        String songAlbum = nullable(message.songAlbum());
        int songDuration = Math.max(0, message.songDurationSeconds());
        boolean songVip = message.songVipOnly();
        String requestId = nullable(message.requestId());
        String requestType = nullable(message.requestType());
        String roomId = nullable(message.roomId());
        String roomName = nullable(message.roomName());
        String requesterName = nullable(message.requesterName());
        long requestExpiresAt = Math.max(0L, message.requestExpiresAt());
        Decision decision = message.decision() == null ? Decision.PENDING : message.decision();
        long receivedAt = validTime(message.receivedAt());
        return new Message(id, kind, title, text, coverUrl, songTitle, artist, songMid,
                songAlbum, songDuration, songVip, receivedAt, decision, requestId, requestType,
                roomId, roomName, requesterName, requestExpiresAt);
    }

    private static String defaultTitle(Kind kind) {
        return switch (kind) {
            case SONG -> "歌曲分享";
            case ROOM_REQUEST -> "房间邀请";
            case TEXT -> "通知";
        };
    }

    /** 兼容旧版统一标题「通知」的已保存服务端通知，按正文补回主标题。 */
    private static String legacyNoticeTitle(String text) {
        if (text == null) {
            return null;
        }
        if (text.contains("自动关闭") || text.contains("已被房主解散")) {
            return "房间已关闭";
        }
        if (text.contains("移出房间")) {
            return "已被移出房间";
        }
        if (text.contains("房主拒绝了歌曲") || text.contains("房主拒绝")) {
            return "添加歌曲被拒绝";
        }
        if (text.contains("已通过审批")) {
            return "添加歌曲已通过";
        }
        if (text.contains("已提交房主审批") || text.contains("已经提交审批")
                || text.contains("的歌曲列表中")) {
            return "歌曲审批";
        }
        if (text.contains("没有添加歌曲的权限") || text.contains("房间歌曲数量已达上限")
                || text.contains("无法审批")) {
            return "添加歌曲失败";
        }
        if (text.contains("没有删除歌曲的权限")) {
            return "删除歌曲失败";
        }
        if (text.contains("没有这个操作权限")) {
            return "播放控制失败";
        }
        if (text.contains("只有房主可以删除房间")) {
            return "删除房间失败";
        }
        if (text.contains("无法转让房主")) {
            return "转让房主失败";
        }
        if (text.contains("拒绝了房间") || text.contains("拒绝了") && text.contains("邀请")) {
            return "邀请被拒绝";
        }
        if (text.contains("临时房主")) {
            return "房主变更";
        }
        if (text.contains("重新成为") && text.contains("房主")) {
            return "房主恢复";
        }
        if (text.contains("该玩家当前不在线") || text.contains("该玩家没有安装模组")
                || text.contains("该玩家已经在其他房间")) {
            return "邀请失败";
        }
        if (text.contains("房间人数已满")) {
            return "房间人数已满";
        }
        if (text.contains("房间不存在") || text.contains("你已经在其他房间里了")) {
            return "加入房间失败";
        }
        if (text.contains("房间名不能为空") || text.contains("已经有同名房间")
                || text.contains("房间数量已达上限") || text.contains("你已经在房间里了")) {
            return "创建房间失败";
        }
        return null;
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return value.strip().replaceAll("\\s+", " ");
    }

    private static String orDefault(String value, String fallback) {
        String normalized = normalize(value);
        return normalized.isEmpty() ? fallback : normalized;
    }

    private static String nullable(String value) {
        String normalized = normalize(value);
        return normalized.isEmpty() ? null : normalized;
    }

    private static long validTime(long receivedAt) {
        return receivedAt <= 0L ? System.currentTimeMillis() : receivedAt;
    }

    private static void saveLocked() {
        try {
            State state = new State();
            state.messages = List.copyOf(MESSAGES);
            state.hasNew = HAS_NEW.peek();
            state.unread = unread;
            if (!LocalCrypto.writePrivate(messagesFile(), GSON.toJson(state), CONTEXT)) {
                NanaMusicPlayer.LOGGER.warn("[messages] failed to persist messages");
            }
        } catch (Exception error) {
            NanaMusicPlayer.LOGGER.warn("[messages] failed to persist messages", error);
        }
    }

    private static Path messagesFile() {
        return MusicCache.metaDir().resolve(FILE_NAME);
    }
}

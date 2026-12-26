package com.nana.musicplayer.server;

import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.network.Payloads;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务端房间注册表：维护权威的房间、房主、成员与播放权限。
 *
 * <p>规则：</p>
 * <ul>
 *   <li>创建者是初始房主并拥有全部权限，房主可转让；</li>
 *   <li>成员默认只有加歌/删歌权限（addSongs），播放控制默认关闭；加歌/删歌审批开关与 addSongs
 *       独立且默认开启，房主始终免审批；</li>
 *   <li>房主离开后，剩余成员中的第一位成为十分钟的临时房主；原房主在窗口期内重新加入会被恢复，
 *       窗口期结束后临时房主转正；</li>
 *   <li>房间连续空闲十分钟后删除：成员少于两人、当前未播放，或距上次活动/预计播放结束已超过
 *       十分钟且没有新的播放指令时，开始计入空闲；</li>
 *   <li>最多十个房间，每个房间最多十名成员。</li>
 * </ul>
 */
@EventBusSubscriber(modid = NanaMusicPlayer.MODID)
public final class RoomManager {
    public static final int MAX_ROOMS = 10;
    public static final int MAX_MEMBERS = 10;
    private static final long HOST_GRACE_MS = 10L * 60L * 1000L;
    private static final long IDLE_TIMEOUT_MS = 10L * 60L * 1000L;
    private static final long INVITE_TIMEOUT_MS = 180L * 1000L;
    private static final int TICK_INTERVAL = 100;   // 每 100 tick 检查一次（约 5 秒）
    private static final int MAX_URL_LENGTH = 2048;
    private static final int MAX_DURATION_SECONDS = 24 * 60 * 60;

    /** 一名成员的权限。 */
    public record Perms(boolean addSongs, boolean playPause, boolean prevNext, boolean seek) {
        public static final Perms HOST = new Perms(true, true, true, true);
        public static final Perms MEMBER = new Perms(true, false, false, false);
    }

    /** 服务端的一个房间。 */
    public static final class Room {
        private final UUID id;
        private String name;
        private final MinecraftServer server;
        private UUID hostId;
        private boolean provisionalHost;
        private UUID previousHostId;
        private long hostGraceUntil;
        private final LinkedHashMap<UUID, String> members = new LinkedHashMap<>();
        private final Map<UUID, Perms> perms = new ConcurrentHashMap<>();
        private final List<Payloads.RoomSongEntry> songs = new ArrayList<>();
        /** 成员加歌/删歌是否需要房主审批；默认开启，只保存在服务端内存中。 */
        private boolean approveSongAdds = true;
        private boolean hasPlaying;
        private long idleSince;
        private long lastActivity = System.currentTimeMillis();
        /** 当前播放预计结束时间；用于在没有 STOP 的情况下避免长曲被误判为空闲。 */
        private long playbackEndsAt;
        /** 当前/最近一次开始播放的歌曲数据；新成员查询进度时使用。 */
        private PlaybackState playback;
        private long playbackPositionMs;
        private long playbackPositionAt;

        private Room(UUID id, String name, UUID hostId, MinecraftServer server) {
            this.id = id;
            this.name = name;
            this.hostId = hostId;
            this.server = server;
        }
    }

    private static final Map<UUID, Room> ROOMS = new ConcurrentHashMap<>();
    /** 各客户端上报的登录/VIP 状态（只有安装了模组的客户端才会上报）。 */
    private static final Map<UUID, Integer> STATUS = new ConcurrentHashMap<>();
    /** 等待被邀请者答复的房间邀请。 */
    private static final Map<UUID, PendingInvite> INVITES = new ConcurrentHashMap<>();
    /** 等待房主审批的成员加歌/删歌请求。 */
    private static final Map<UUID, PendingSongApproval> SONG_APPROVALS = new ConcurrentHashMap<>();
    /** 等待房主审批的加入房间申请。 */
    private static final Map<UUID, PendingJoinRequest> JOIN_REQUESTS = new ConcurrentHashMap<>();
    private static int tickCounter;

    private record PendingInvite(UUID id, UUID targetId, UUID roomId, UUID inviterId,
                                 long expiresAt) {
    }

    private record PendingSongApproval(UUID id, UUID roomId, UUID hostId, UUID requesterId,
                                       String requesterName, Payloads.RoomSongEntry song,
                                       String afterMid, boolean removal) {
    }

    private record PendingJoinRequest(UUID id, UUID roomId, UUID hostId, UUID requesterId,
                                      String requesterName) {
    }

    /** 服务端保存的当前播放歌曲数据。 */
    private record PlaybackState(UUID senderId, String senderName, String mid, String title,
                                 String artist, String album, String cover, int durationSeconds,
                                 String url, boolean vipOnly) {
    }

    private RoomManager() {
    }

    // ------------------------------------------------------------------ 创建 / 加入 / 离开

    public static void onCreate(Payloads.CreateRoom payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            if (player == null) {
                return;
            }
            String name = payload.name() == null ? "" : payload.name().trim();
            if (name.isEmpty()) {
                notice(player, "创建房间失败", "房间名不能为空");
                return;
            }
            name = com.nana.musicplayer.util.TextWidthLimit.limit(name, 10f);
            if (roomOf(player.getUUID()) != null) {
                notice(player, "创建房间失败", "你已经在房间里了");
                return;
            }
            if (ROOMS.size() >= MAX_ROOMS) {
                notice(player, "创建房间失败", "房间数量已达上限（" + MAX_ROOMS + "）");
                return;
            }
            for (Room room : ROOMS.values()) {
                if (room.name.equals(name)) {
                    notice(player, "创建房间失败", "已经有同名房间了");
                    return;
                }
            }
            Room room = new Room(UUID.randomUUID(), name, player.getUUID(), player.getServer());
            room.members.put(player.getUUID(), player.getGameProfile().getName());
            room.perms.put(player.getUUID(), Perms.HOST);
            ROOMS.put(room.id, room);
            // 创建房间意味着已经进入一个房间，之前收到的其他房间邀请/加入申请立即失效。
            clearInvitesForTarget(room.server, player.getUUID());
            clearJoinRequestsForRequester(room.server, player.getUUID());
            NanaMusicPlayer.LOGGER.info("[room] {} created room {} ({})",
                    player.getGameProfile().getName(), room.name, room.id);
            broadcastRooms();
            sendRoomInfo(room);
        });
    }

    public static void onJoin(Payloads.JoinRoom payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            if (player == null) {
                return;
            }
            Room room = ROOMS.get(payload.roomId());
            if (room == null) {
                notice(player, "加入房间失败", "房间不存在");
                broadcastRooms();
                return;
            }
            Room current = roomOf(player.getUUID());
            if (current != null) {
                if (current.id.equals(room.id)) {
                    sendRoomInfo(room);
                    return;   // 已经在该房间内
                }
                notice(player, "加入房间失败", "你已经在其他房间里了，请先退出");
                return;
            }
            if (!room.members.containsKey(player.getUUID())
                    && room.members.size() >= MAX_MEMBERS) {
                notice(player, "加入房间失败", "房间人数已满（" + MAX_MEMBERS + "）");
                return;
            }
            // 原房主在宽限期内重新加入时直接恢复房主，无需经过新房主审批。
            if (isRestoringHost(room, player.getUUID())) {
                boolean restoredHost = addMember(room, player);
                if (restoredHost) {
                    notice(player, "房主恢复", "你已重新成为房间「" + room.name + "」的房主");
                }
                broadcastRooms();
                sendRoomInfo(room);
                return;
            }
            boolean duplicatePending = JOIN_REQUESTS.values().stream().anyMatch(request ->
                    request.roomId().equals(room.id)
                            && request.requesterId().equals(player.getUUID()));
            if (duplicatePending) {
                notice(player, "加入房间申请", "已提交申请，请等待房主审批");
                return;
            }
            ServerPlayer hostPlayer = online(room.server, room.hostId);
            if (hostPlayer == null) {
                notice(player, "加入房间失败", "房主当前不在线，暂时无法审批");
                return;
            }
            UUID requestId = UUID.randomUUID();
            JOIN_REQUESTS.put(requestId, new PendingJoinRequest(requestId, room.id,
                    room.hostId, player.getUUID(), player.getGameProfile().getName()));
            PacketDistributor.sendToPlayer(hostPlayer, new Payloads.RoomJoinRequest(
                    requestId, room.id, room.name, player.getGameProfile().getName()));
            notice(player, "加入房间申请", "已提交房主审批");
        });
    }

    /** 玩家是否是在宽限期内回归的原房主。 */
    private static boolean isRestoringHost(Room room, UUID playerId) {
        return room.provisionalHost && room.previousHostId != null
                && room.previousHostId.equals(playerId)
                && System.currentTimeMillis() <= room.hostGraceUntil;
    }

    public static void onLeave(Payloads.LeaveRoom payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : roomOf(player.getUUID());
            if (room != null) {
                leave(room, player);
            }
        });
    }

    public static void onDelete(Payloads.DeleteRoom payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            if (player == null) {
                return;
            }
            Room room = ROOMS.get(payload.roomId());
            if (room == null) {
                return;
            }
            if (!room.hostId.equals(player.getUUID())) {
                notice(player, "删除房间失败", "只有房主可以删除房间");
                return;
            }
            ROOMS.remove(room.id);
            clearRequestsForRoom(room);
            NanaMusicPlayer.LOGGER.info("[room] {} deleted room {}",
                    player.getGameProfile().getName(), room.name);
            for (UUID member : room.members.keySet()) {
                ServerPlayer online = online(room.server, member);
                if (online != null) {
                    notice(online, "房间已关闭", "房间「" + room.name + "」已被房主解散");
                }
            }
            broadcastRooms();
            sendEmptyRoomInfo(room);
        });
    }

    /** 房主在房间标题旁编辑房间名称；空名、重名和服务端最终的限制都在这里校验。 */
    public static void onRename(Payloads.RenameRoom payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            if (player == null || payload.roomId() == null) {
                return;
            }
            Room room = ROOMS.get(payload.roomId());
            if (room == null) {
                return;
            }
            if (!room.hostId.equals(player.getUUID())) {
                notice(player, "修改房间名称失败", "只有房主可以修改房间名称");
                return;
            }
            String name = payload.name() == null ? "" : payload.name().trim();
            if (name.isEmpty()) {
                notice(player, "修改房间名称失败", "房间名不能为空");
                return;
            }
            name = com.nana.musicplayer.util.TextWidthLimit.limit(name, 10f);
            if (name.equals(room.name)) {
                sendRoomInfo(room);
                return;
            }
            for (Room other : ROOMS.values()) {
                if (other != room && other.name.equals(name)) {
                    notice(player, "修改房间名称失败", "已经有同名房间了");
                    return;
                }
            }
            String oldName = room.name;
            room.name = name;
            NanaMusicPlayer.LOGGER.info("[room] {} renamed room {} -> {}",
                    player.getGameProfile().getName(), oldName, name);
            broadcastRooms();
            sendRoomInfo(room);
        });
    }

    // ------------------------------------------------------------------ 成员管理

    public static void onKick(Payloads.KickMember payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : ROOMS.get(payload.roomId());
            if (room == null || !room.hostId.equals(player.getUUID())) {
                return;
            }
            if (payload.target().equals(room.hostId)) {
                return;
            }
            String kickedName = room.members.remove(payload.target());
            room.perms.remove(payload.target());
            invalidateApprovalsForRequester(room, payload.target());
            ServerPlayer target = online(room.server, payload.target());
            if (target != null) {
                notice(target, "已被移出房间", "你已被移出房间「" + room.name + "」");
                sendRemovedRoomInfo(room, target);
            }
            if (kickedName != null) {
                NanaMusicPlayer.LOGGER.info("[room] {} kicked {} from {}",
                        player.getGameProfile().getName(), kickedName, room.name);
            }
            cleanupIfEmpty(room);
            broadcastRooms();
            sendRoomInfo(room);
        });
    }

    public static void onTransferHost(Payloads.TransferHost payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : ROOMS.get(payload.roomId());
            if (room == null || !room.hostId.equals(player.getUUID())) {
                return;
            }
            if (!room.members.containsKey(payload.target())
                    || room.hostId.equals(payload.target())) {
                return;
            }
            if (online(room.server, payload.target()) == null) {
                notice(player, "转让房主失败", "对方当前不在线，无法转让房主");
                return;
            }
            UUID previous = room.hostId;
            room.hostId = payload.target();
            room.provisionalHost = false;
            room.hostGraceUntil = 0L;
            room.previousHostId = null;
            room.perms.put(room.hostId, Perms.HOST);
            room.perms.put(previous, Perms.MEMBER);
            clearApprovalsForHost(room, previous);
            NanaMusicPlayer.LOGGER.info("[room] {} handed {} to {}",
                    player.getGameProfile().getName(), room.name, room.members.get(room.hostId));
            broadcastRooms();
            sendRoomInfo(room);
        });
    }

    public static void onInvite(Payloads.InviteMembers payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : ROOMS.get(payload.roomId());
            if (room == null || !room.hostId.equals(player.getUUID())) {
                return;
            }
            for (UUID target : payload.targets()) {
                if (room.members.size() >= MAX_MEMBERS) {
                    notice(player, "邀请失败", "房间人数已满（" + MAX_MEMBERS + "）");
                    break;
                }
                if (room.members.containsKey(target)) {
                    continue;   // 已经在该房间内
                }
                ServerPlayer online = online(room.server, target);
                if (online == null) {
                    notice(player, "邀请失败", "该玩家当前不在线");
                    continue;
                }
                if (!isModded(target)) {
                    notice(player, "邀请失败", "该玩家没有安装模组");
                    continue;
                }
                if (roomOf(target) != null) {
                    notice(player, "邀请失败", "该玩家已经在其他房间里了");
                    continue;
                }
                UUID requestId = UUID.randomUUID();
                long expiresAt = System.currentTimeMillis() + INVITE_TIMEOUT_MS;
                INVITES.put(requestId, new PendingInvite(requestId, target, room.id,
                        player.getUUID(), expiresAt));
                PacketDistributor.sendToPlayer(online, new Payloads.RoomInvite(
                        requestId, room.id, room.name, player.getGameProfile().getName(),
                        online.getGameProfile().getName(), expiresAt));
            }
        });
    }

    /** 被邀请者接受/拒绝邀请；只有实际目标玩家能处理该请求。 */
    public static void onInviteResponse(Payloads.RoomInviteResponse payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            if (player == null || payload.requestId() == null) {
                return;
            }
            PendingInvite invite = INVITES.get(payload.requestId());
            if (invite == null || !invite.targetId().equals(player.getUUID())) {
                sendInviteResult(player, payload.requestId(), false, false, "邀请已失效");
                return;
            }
            long now = System.currentTimeMillis();
            if (invite.expiresAt() <= now) {
                INVITES.remove(invite.id());
                sendInviteResult(player, invite.id(), false, false, "邀请已过期");
                return;
            }
            Room room = ROOMS.get(invite.roomId());
            if (room == null) {
                INVITES.remove(invite.id());
                sendInviteResult(player, invite.id(), false, false, "房间已关闭");
                return;
            }
            if (!payload.accept()) {
                INVITES.remove(invite.id());
                sendInviteResult(player, invite.id(), false, true, "");
                ServerPlayer inviter = online(room.server, invite.inviterId());
                if (inviter != null) {
                    notice(inviter, "邀请被拒绝", "玩家「" + player.getGameProfile().getName()
                            + "」拒绝了房间「" + room.name + "」的邀请");
                }
                return;
            }
            if (roomOf(player.getUUID()) != null) {
                sendInviteResult(player, invite.id(), true, false, "你已经在其他房间里了");
                return;
            }
            if (room.members.size() >= MAX_MEMBERS) {
                sendInviteResult(player, invite.id(), true, false, "房间人数已满");
                return;
            }
            INVITES.remove(invite.id());
            addMember(room, player);
            sendInviteResult(player, invite.id(), true, true, "");
            broadcastRooms();
            sendRoomInfo(room);
        });
    }

    private static void sendInviteResult(ServerPlayer player, UUID requestId, boolean accepted,
                                         boolean success, String message) {
        PacketDistributor.sendToPlayer(player, new Payloads.RoomInviteResult(requestId, accepted,
                success, message == null ? "" : message));
    }

    /** 房主同意或拒绝一条加入房间申请；通过后才会真正把申请人加入房间。 */
    public static void onJoinApprovalResponse(Payloads.RoomJoinApprovalResponse payload,
                                              IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer hostPlayer = serverPlayer(context);
            if (hostPlayer == null || payload.requestId() == null) {
                return;
            }
            PendingJoinRequest request = JOIN_REQUESTS.get(payload.requestId());
            if (request == null) {
                sendJoinResult(hostPlayer, payload.requestId(), false, false, "审批请求已失效");
                return;
            }
            if (!request.hostId().equals(hostPlayer.getUUID())) {
                sendJoinResult(hostPlayer, payload.requestId(), false, false, "你不是该申请的审批人");
                return;
            }
            Room room = ROOMS.get(request.roomId());
            if (room == null) {
                JOIN_REQUESTS.remove(request.id());
                sendJoinResult(hostPlayer, request.id(), false, false, "房间已关闭");
                return;
            }
            if (!room.hostId.equals(hostPlayer.getUUID())) {
                JOIN_REQUESTS.remove(request.id());
                sendJoinResult(hostPlayer, request.id(), false, false, "你已不是房主");
                return;
            }
            if (!payload.accept()) {
                JOIN_REQUESTS.remove(request.id());
                sendJoinResult(hostPlayer, request.id(), false, true, "");
                ServerPlayer requester = online(room.server, request.requesterId());
                if (requester != null) {
                    notice(requester, "加入房间被拒绝",
                            "房主拒绝了你的加入房间「" + room.name + "」申请");
                }
                return;
            }
            ServerPlayer requester = online(room.server, request.requesterId());
            if (requester == null) {
                JOIN_REQUESTS.remove(request.id());
                sendJoinResult(hostPlayer, request.id(), true, false, "对方当前不在线");
                return;
            }
            if (roomOf(requester.getUUID()) != null) {
                JOIN_REQUESTS.remove(request.id());
                sendJoinResult(hostPlayer, request.id(), true, false,
                        "对方已经在其他房间里了");
                return;
            }
            if (room.members.size() >= MAX_MEMBERS) {
                JOIN_REQUESTS.remove(request.id());
                sendJoinResult(hostPlayer, request.id(), true, false,
                        "房间人数已满（" + MAX_MEMBERS + "）");
                return;
            }
            JOIN_REQUESTS.remove(request.id());
            addMember(room, requester);
            sendJoinResult(hostPlayer, request.id(), true, true, "");
            notice(requester, "加入房间已通过",
                    "房主同意了你的申请，你已加入房间「" + room.name + "」");
            broadcastRooms();
            sendRoomInfo(room);
        });
    }

    private static void sendJoinResult(ServerPlayer player, UUID requestId, boolean accepted,
                                       boolean success, String message) {
        if (player == null || requestId == null) {
            return;
        }
        PacketDistributor.sendToPlayer(player, new Payloads.RoomJoinResult(requestId, accepted,
                success, message == null ? "" : message));
    }

    public static void onSetPerms(Payloads.SetPerms payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : ROOMS.get(payload.roomId());
            if (room == null || !room.hostId.equals(player.getUUID())) {
                return;
            }
            if (!room.members.containsKey(payload.memberId())
                    || payload.memberId().equals(room.hostId)) {
                return;
            }
            room.perms.put(payload.memberId(), new Perms(payload.addSongs(), payload.playPause(),
                    payload.prevNext(), payload.seek()));
            if (!payload.addSongs()) {
                // 权限被收回后，之前尚未审批的加歌/删歌请求立即失效。
                invalidateApprovalsForRequester(room, payload.memberId());
            }
            NanaMusicPlayer.LOGGER.info("[room] perms for {} -> add={} play={} next={} seek={}",
                    room.members.get(payload.memberId()), payload.addSongs(), payload.playPause(),
                    payload.prevNext(), payload.seek());
            sendRoomInfo(room);
        });
    }

    // ------------------------------------------------------------------ 客户端状态

    public static void onReportStatus(Payloads.ReportStatus payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            if (player == null) {
                return;
            }
            int status = Math.max(0, Math.min(3, payload.status()));
            Integer previous = STATUS.put(player.getUUID(), status);
            if (previous == null || previous != status) {
                // 刷新该玩家所在房间的成员行。
                Room room = roomOf(player.getUUID());
                if (room != null) {
                    sendRoomInfo(room);
                }
            }
        });
    }

    @SubscribeEvent
    public static void onPlayerDisconnect(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            STATUS.remove(player.getUUID());
            if (player.getServer() != null) {
                clearJoinRequestsForRequester(player.getServer(), player.getUUID());
            }
            Room room = roomOf(player.getUUID());
            if (room != null) {
                leave(room, player);
            }
        }
    }

    /** 是否已收到该玩家的 Mod 客户端上线/状态上报（用于判断客户端是否安装模组）。 */
    public static boolean isModded(UUID playerId) {
        return playerId != null && STATUS.containsKey(playerId);
    }

    /** 该 Mod 客户端上报的登录/VIP 状态；0 表示普通（非 VIP/SVIP）状态或尚未上报，1 为已登出、2 为 VIP、3 为 SVIP。 */
    public static int statusOf(UUID playerId) {
        return STATUS.getOrDefault(playerId, 0);
    }

    // ------------------------------------------------------------------ 房间歌单

    public static void onAddRoomSong(Payloads.AddRoomSong payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : ROOMS.get(payload.roomId());
            if (room == null || !room.members.containsKey(player.getUUID())) {
                return;
            }
            Perms perms = room.perms.getOrDefault(player.getUUID(), Perms.MEMBER);
            if (!perms.addSongs()) {
                notice(player, "添加歌曲失败", "你没有添加歌曲的权限");
                return;
            }
            Payloads.RoomSongEntry song = SongShareManager.cleanSong(payload.song());
            if (song == null || song.mid().isBlank()) {
                return;
            }
            if (room.songs.stream().anyMatch(existing -> existing.mid().equals(song.mid()))) {
                return;   // 已经存在
            }
            if (room.songs.size() >= 200) {
                notice(player, "添加歌曲失败", "房间歌曲数量已达上限");
                return;
            }
            boolean host = room.hostId.equals(player.getUUID());
            if (!host && room.approveSongAdds) {
                boolean duplicatePending = SONG_APPROVALS.values().stream().anyMatch(request ->
                        request.roomId().equals(room.id)
                                && request.requesterId().equals(player.getUUID())
                                && request.song().mid().equals(song.mid()));
                if (duplicatePending) {
                    notice(player, "歌曲审批", "这首歌已经提交审批，请等待房主处理");
                    return;
                }
                ServerPlayer hostPlayer = online(room.server, room.hostId);
                if (hostPlayer == null) {
                    notice(player, "添加歌曲失败", "房主当前不在线，暂时无法审批");
                    return;
                }
                UUID requestId = UUID.randomUUID();
                SONG_APPROVALS.put(requestId, new PendingSongApproval(requestId, room.id,
                        room.hostId, player.getUUID(), player.getGameProfile().getName(), song,
                        payload.afterMid(), false));
                PacketDistributor.sendToPlayer(hostPlayer, new Payloads.RoomSongApproval(
                        requestId, room.id, room.name, player.getGameProfile().getName(), song,
                        false));
                notice(player, "歌曲审批", "已提交房主审批");
                return;
            }
            insertRoomSong(room, song, payload.afterMid());
            sendRoomSongs(room);
        });
    }

    /** 把歌曲追加到房间歌曲末尾，或插到 afterMid 指定的歌曲之后；目标已不存在时回退为追加。 */
    private static void insertRoomSong(Room room, Payloads.RoomSongEntry song, String afterMid) {
        int insertAt = room.songs.size();
        if (afterMid != null && !afterMid.isBlank()) {
            for (int i = 0; i < room.songs.size(); i++) {
                if (afterMid.equals(room.songs.get(i).mid())) {
                    insertAt = i + 1;
                    break;
                }
            }
        }
        room.songs.add(insertAt, song);
    }

    /** 房主审批一条成员加歌/删歌请求；拒绝或同意都会通知请求者并更新房主消息卡片。 */
    public static void onSongApprovalResponse(Payloads.RoomSongApprovalResponse payload,
                                              IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            if (player == null || payload.requestId() == null) {
                return;
            }
            PendingSongApproval request = SONG_APPROVALS.get(payload.requestId());
            if (request == null || !request.hostId().equals(player.getUUID())) {
                sendSongApprovalResult(player, payload.requestId(), false, false, "审批请求已失效");
                return;
            }
            Room room = ROOMS.get(request.roomId());
            if (room == null) {
                SONG_APPROVALS.remove(request.id());
                sendSongApprovalResult(player, request.id(), false, false, "房间已关闭");
                return;
            }
            if (!room.hostId.equals(player.getUUID())) {
                sendSongApprovalResult(player, request.id(), false, false, "你已不是房主");
                return;
            }
            Perms requesterPerms = room.perms.getOrDefault(request.requesterId(), Perms.MEMBER);
            if (!room.members.containsKey(request.requesterId()) || !requesterPerms.addSongs()) {
                SONG_APPROVALS.remove(request.id());
                sendSongApprovalResult(player, request.id(), false, false,
                        "请求者已没有添加/删除歌曲的权限");
                return;
            }
            if (!payload.accept()) {
                SONG_APPROVALS.remove(request.id());
                sendSongApprovalResult(player, request.id(), false, true, "");
                ServerPlayer requester = online(room.server, request.requesterId());
                if (requester != null) {
                    if (request.removal()) {
                        notice(requester, "删除歌曲被拒绝", "房主拒绝了歌曲「"
                                + request.song().title() + "」从房间「" + room.name + "」移除");
                    } else {
                        notice(requester, "添加歌曲被拒绝", "房主拒绝了歌曲「"
                                + request.song().title() + "」加入房间「" + room.name + "」");
                    }
                }
                return;
            }
            if (request.removal()) {
                boolean removed = room.songs.removeIf(existing ->
                        existing.mid().equals(request.song().mid()));
                SONG_APPROVALS.remove(request.id());
                sendSongApprovalResult(player, request.id(), true, true, "");
                noticeRequester(room, request, removed ? "删除歌曲已通过" : "歌曲审批",
                        removed ? "你的歌曲「" + request.song().title()
                                + "」已通过审批并从房间「" + room.name + "」移除"
                                : "歌曲「" + request.song().title() + "」已经不在房间「"
                                + room.name + "」的歌曲列表中");
                if (removed) {
                    sendRoomSongs(room);
                }
                return;
            }
            if (room.songs.stream().anyMatch(existing ->
                    existing.mid().equals(request.song().mid()))) {
                SONG_APPROVALS.remove(request.id());
                sendSongApprovalResult(player, request.id(), true, true, "");
                noticeRequester(room, request, "歌曲审批", "歌曲「" + request.song().title()
                        + "」已经在房间「" + room.name + "」的歌曲列表中");
                return;
            }
            if (room.songs.size() >= 200) {
                sendSongApprovalResult(player, request.id(), true, false,
                        "房间歌曲数量已达上限，请先删除一些歌曲");
                return;
            }
            insertRoomSong(room, request.song(), request.afterMid());
            SONG_APPROVALS.remove(request.id());
            sendSongApprovalResult(player, request.id(), true, true, "");
            noticeRequester(room, request, "添加歌曲已通过", "你的歌曲「"
                    + request.song().title() + "」已通过审批并加入房间「" + room.name + "」");
            sendRoomSongs(room);
        });
    }

    private static void noticeRequester(Room room, PendingSongApproval request, String title,
                                        String message) {
        ServerPlayer requester = online(room.server, request.requesterId());
        if (requester != null) {
            notice(requester, title, message);
        }
    }

    private static void sendSongApprovalResult(ServerPlayer player, UUID requestId,
                                               boolean accepted, boolean success, String message) {
        PacketDistributor.sendToPlayer(player, new Payloads.RoomSongApprovalResult(requestId,
                accepted, success, message == null ? "" : message));
    }

    /** 房主在房间设置中切换加歌/删歌审批开关。 */
    public static void onSetRoomApproval(Payloads.SetRoomApproval payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : ROOMS.get(payload.roomId());
            if (room == null || !room.hostId.equals(player.getUUID())) {
                return;
            }
            room.approveSongAdds = payload.approveSongAdds();
            sendRoomInfo(room);
        });
    }

    public static void onRemoveRoomSong(Payloads.RemoveRoomSong payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : ROOMS.get(payload.roomId());
            if (room == null || !room.members.containsKey(player.getUUID())) {
                return;
            }
            Perms perms = room.perms.getOrDefault(player.getUUID(), Perms.MEMBER);
            if (!perms.addSongs()) {
                notice(player, "删除歌曲失败", "你没有删除歌曲的权限");
                return;
            }
            Payloads.RoomSongEntry song = room.songs.stream()
                    .filter(existing -> existing.mid().equals(payload.mid()))
                    .findFirst().orElse(null);
            if (song == null) {
                return;
            }
            boolean host = room.hostId.equals(player.getUUID());
            if (!host && room.approveSongAdds) {
                boolean duplicatePending = SONG_APPROVALS.values().stream().anyMatch(request ->
                        request.roomId().equals(room.id)
                                && request.requesterId().equals(player.getUUID())
                                && request.removal()
                                && request.song().mid().equals(song.mid()));
                if (duplicatePending) {
                    notice(player, "歌曲审批", "这首歌已经提交删除审批，请等待房主处理");
                    return;
                }
                ServerPlayer hostPlayer = online(room.server, room.hostId);
                if (hostPlayer == null) {
                    notice(player, "删除歌曲失败", "房主当前不在线，暂时无法审批");
                    return;
                }
                UUID requestId = UUID.randomUUID();
                SONG_APPROVALS.put(requestId, new PendingSongApproval(requestId, room.id,
                        room.hostId, player.getUUID(), player.getGameProfile().getName(), song,
                        "", true));
                PacketDistributor.sendToPlayer(hostPlayer, new Payloads.RoomSongApproval(
                        requestId, room.id, room.name, player.getGameProfile().getName(), song,
                        true));
                notice(player, "删除歌曲审批", "已提交房主审批");
                return;
            }
            if (room.songs.removeIf(existing -> existing.mid().equals(payload.mid()))) {
                sendRoomSongs(room);
            }
        });
    }

    // ------------------------------------------------------------------ 播放同步

    public static void onRoomPlayback(Payloads.RoomPlayback payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : ROOMS.get(payload.roomId());
            if (room == null || !room.members.containsKey(player.getUUID())) {
                return;
            }
            Perms perms = room.perms.getOrDefault(player.getUUID(), Perms.MEMBER);
            boolean allowed = switch (payload.action()) {
                // 开始/停止播放由 playPause 管理；上一首/下一首本身会开始新曲目，
                // 因此 prevNext 也允许发送 PLAY（否则 next/previous 无法同步给房间）。
                case PLAY -> perms.playPause() || perms.prevNext();
                case STOP, PAUSE, RESUME -> perms.playPause();
                case NEXT, PREV -> perms.prevNext();
                case SEEK -> perms.seek();
            };
            if (!allowed) {
                notice(player, "播放控制失败", "你没有这个操作权限");
                return;
            }

            // 服务端不信任客户端传来的播放数据：裁剪文本、限制时长、校验 URL。
            Payloads.RoomSongEntry cleaned = SongShareManager.cleanSong(new Payloads.RoomSongEntry(
                    payload.mid(), payload.title(), payload.artist(), payload.album(), payload.cover(),
                    payload.durationSeconds(), payload.vipOnly()));
            if (cleaned == null) {
                notice(player, "播放控制失败", "房间播放数据无效");
                return;
            }
            if (payload.action() == Payloads.PlaybackAction.PLAY && cleaned.mid().isBlank()) {
                notice(player, "播放控制失败", "歌曲 ID 无效");
                return;
            }
            String mid = cleaned.mid();
            boolean vipOnly = cleaned.vipOnly();
            if (!vipOnly) {
                // 房间歌曲列表里已明确标记为 VIP 的歌，即使客户端把标记改成 false 也按 VIP 处理。
                for (Payloads.RoomSongEntry existing : room.songs) {
                    if (existing.mid().equals(mid) && existing.vipOnly()) {
                        vipOnly = true;
                        break;
                    }
                }
            }
            if (payload.action() == Payloads.PlaybackAction.PLAY && vipOnly
                    && statusOf(player.getUUID()) < Payloads.MemberEntry.STATUS_VIP) {
                // VIP 拦截静默处理：服务端仍然拒绝该播放，但不向发送者写入通知消息。
                NanaMusicPlayer.LOGGER.info("[room] ignored VIP playback from {} in room {} ({})",
                        player.getGameProfile().getName(), room.id, mid);
                return;
            }
            String url = payload.url() == null ? "" : payload.url().strip();
            if (url.length() > MAX_URL_LENGTH) {
                notice(player, "播放控制失败", "音频链接过长");
                return;
            }
            if (!url.isBlank() && !isValidRoomAudioUrl(url)) {
                notice(player, "播放控制失败", "音频链接无效");
                return;
            }
            if (payload.action() == Payloads.PlaybackAction.PLAY && url.isBlank()) {
                notice(player, "播放控制失败", "音频链接为空");
                return;
            }
            int duration = Math.min(cleaned.durationSeconds(), MAX_DURATION_SECONDS);
            long durationMs = duration > 0 ? duration * 1000L : MAX_DURATION_SECONDS * 1000L;
            long position = Math.min(Math.max(0L, payload.positionMs()), durationMs);

            long now = System.currentTimeMillis();
            if (payload.action() == Payloads.PlaybackAction.PLAY) {
                room.playback = new PlaybackState(player.getUUID(), player.getGameProfile().getName(),
                        mid, cleaned.title(), cleaned.artist(), cleaned.album(), cleaned.cover(),
                        duration, url, vipOnly);
            }
            room.hasPlaying = switch (payload.action()) {
                case PLAY, NEXT, PREV, RESUME -> true;
                case PAUSE, STOP -> false;
                case SEEK -> room.hasPlaying;
            };
            switch (payload.action()) {
                case PLAY, PAUSE, RESUME, SEEK -> {
                    room.playbackPositionMs = position;
                    room.playbackPositionAt = now;
                }
                case NEXT, PREV -> {
                    room.playbackPositionMs = 0L;
                    room.playbackPositionAt = now;
                }
                case STOP -> {
                    // 保留最近一次歌曲数据，方便之后 RESUME；是否播放由 hasPlaying 控制。
                    room.playbackPositionMs = position;
                    room.playbackPositionAt = now;
                }
            }
            switch (payload.action()) {
                case PLAY, RESUME, NEXT, PREV, SEEK ->
                        room.playbackEndsAt = now + Math.max(0L, durationMs - position);
                case PAUSE, STOP -> room.playbackEndsAt = 0L;
            }
            if (room.hasPlaying) {
                room.idleSince = 0L;
            }
            room.lastActivity = now;

            // 控制类事件沿用服务端保存的当前歌曲数据，PLAY 使用这次校验后的新数据。
            PlaybackState state = room.playback;
            boolean useStored = state != null && payload.action() != Payloads.PlaybackAction.PLAY;
            Payloads.RoomPlaybackEvent event = new Payloads.RoomPlaybackEvent(room.id,
                    player.getGameProfile().getName(), payload.action(),
                    useStored ? state.mid() : mid,
                    useStored ? state.title() : cleaned.title(),
                    useStored ? state.artist() : cleaned.artist(),
                    useStored ? state.album() : cleaned.album(),
                    useStored ? state.cover() : cleaned.cover(),
                    useStored ? state.durationSeconds() : duration,
                    useStored ? state.url() : url,
                    position,
                    useStored ? state.vipOnly() : vipOnly);
            for (UUID member : room.members.keySet()) {
                if (member.equals(player.getUUID())) {
                    continue;
                }
                ServerPlayer online = online(room.server, member);
                if (online != null) {
                    PacketDistributor.sendToPlayer(online, event);
                }
            }
        });
    }

    /** 新入房或被降为成员的玩家询问当前播放歌曲与进度，仅回复给请求者。 */
    public static void onRequestRoomPlayback(Payloads.RequestRoomPlayback payload,
                                             IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : ROOMS.get(payload.roomId());
            if (room == null || !room.members.containsKey(player.getUUID())) {
                return;
            }
            PlaybackState state = room.playback;
            if (!room.hasPlaying || state == null) {
                return;
            }
            long now = System.currentTimeMillis();
            long durationMs = state.durationSeconds() > 0
                    ? state.durationSeconds() * 1000L : MAX_DURATION_SECONDS * 1000L;
            long position = room.playbackPositionMs
                    + Math.max(0L, now - room.playbackPositionAt);
            position = Math.min(position, durationMs);
            if (state.durationSeconds() > 0 && now >= room.playbackEndsAt + 2000L) {
                return;   // 已超过预计结束时间，不把已经结束的歌曲发给新成员
            }
            PacketDistributor.sendToPlayer(player, new Payloads.RoomPlaybackEvent(room.id,
                    state.senderName(), Payloads.PlaybackAction.PLAY, state.mid(), state.title(),
                    state.artist(), state.album(), state.cover(), state.durationSeconds(),
                    state.url(), position, state.vipOnly()));
        });
    }

    // ------------------------------------------------------------------ 请求

    public static void onRequestPlayers(Payloads.RequestPlayers payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            if (player == null || player.getServer() == null) {
                return;
            }
            Room room = roomOf(player.getUUID());
            List<Payloads.MemberEntry> players = new ArrayList<>();
            for (ServerPlayer other : player.getServer().getPlayerList().getPlayers()) {
                if (other.getUUID().equals(player.getUUID())) {
                    continue;
                }
                if (roomOf(other.getUUID()) != null) {
                    continue;   // 已经在其他房间中：不能再加入新房间
                }
                Integer status = STATUS.get(other.getUUID());
                if (status == null) {
                    continue;   // 没有安装 Nana 客户端：邀请没有意义
                }
                players.add(new Payloads.MemberEntry(other.getUUID(),
                        other.getGameProfile().getName(), false, false, false, false, false, status));
            }
            players.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
            PacketDistributor.sendToPlayer(player, new Payloads.PlayerList(players));
        });
    }

    public static void onRequestRooms(Payloads.RequestRooms payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            if (player != null) {
                PacketDistributor.sendToPlayer(player, new Payloads.RoomList(summaries()));
            }
        });
    }

    /** 把房间状态发给一名玩家，但不把该玩家加入房间。 */
    public static void onRequestRoomInfo(Payloads.RequestRoomInfo payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            Room room = player == null ? null : ROOMS.get(payload.roomId());
            if (room == null) {
                return;
            }
            PacketDistributor.sendToPlayer(player, roomInfo(room));
            PacketDistributor.sendToPlayer(player, new Payloads.RoomSongs(room.id, List.copyOf(room.songs)));
        });
    }

    // ------------------------------------------------------------------ 定时规则

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (++tickCounter < TICK_INTERVAL) {
            return;
        }
        tickCounter = 0;
        long now = System.currentTimeMillis();
        INVITES.values().removeIf(invite -> invite.expiresAt() <= now);
        boolean changed = false;
        for (Room room : List.copyOf(ROOMS.values())) {
            // 宽限期结束后，临时房主转为正式房主。
            if (room.provisionalHost && now > room.hostGraceUntil) {
                room.provisionalHost = false;
                room.previousHostId = null;
                NanaMusicPlayer.LOGGER.info("[room] {} is now the permanent host of {}",
                        room.members.get(room.hostId), room.name);
                changed = true;
            }
            // 少于两人、当前未播放，或超过预计播放结束时间后仍无新播放指令时进入空闲计时。
            long activeUntil = Math.max(room.lastActivity, room.playbackEndsAt);
            boolean idle = room.members.size() < 2 || !room.hasPlaying
                    || now - activeUntil >= IDLE_TIMEOUT_MS;
            if (idle) {
                if (room.idleSince == 0L) {
                    room.idleSince = now;
                } else if (now - room.idleSince >= IDLE_TIMEOUT_MS) {
                    ROOMS.remove(room.id);
                    clearRequestsForRoom(room);
                    NanaMusicPlayer.LOGGER.info("[room] room {} deleted after being idle", room.name);
                    for (UUID member : room.members.keySet()) {
                        ServerPlayer online = online(room.server, member);
                        if (online != null) {
                            notice(online, "房间已关闭",
                                    "房间「" + room.name + "」长时间没有播放，已自动关闭");
                        }
                    }
                    sendEmptyRoomInfo(room);
                    changed = true;
                    continue;
                }
            } else {
                room.idleSince = 0L;
            }
        }
        if (changed) {
            broadcastRooms();
            for (Room room : ROOMS.values()) {
                sendRoomInfo(room);
            }
        }
    }

    // ------------------------------------------------------------------ 辅助方法

    /** 把在线玩家加入房间；返回是否恢复了原房主身份。调用方负责校验人数/是否已在房间。 */
    private static boolean addMember(Room room, ServerPlayer player) {
        boolean restoredHost = false;
        if (room.provisionalHost && room.previousHostId != null
                && room.previousHostId.equals(player.getUUID())
                && System.currentTimeMillis() <= room.hostGraceUntil) {
            UUID provisional = room.hostId;
            room.hostId = player.getUUID();
            room.provisionalHost = false;
            room.hostGraceUntil = 0L;
            room.perms.put(provisional, Perms.MEMBER);
            room.perms.put(player.getUUID(), Perms.HOST);
            clearApprovalsForHost(room, provisional);
            restoredHost = true;
        }
        room.members.put(player.getUUID(), player.getGameProfile().getName());
        room.perms.putIfAbsent(player.getUUID(),
                room.hostId.equals(player.getUUID()) ? Perms.HOST : Perms.MEMBER);
        // 已经进入这个房间，之前收到的其他房间邀请/加入申请立即失效。
        clearInvitesForTarget(room.server, player.getUUID());
        clearJoinRequestsForRequester(room.server, player.getUUID());
        return restoredHost;
    }

    private static void leave(Room room, ServerPlayer player) {
        boolean wasHost = room.hostId.equals(player.getUUID());
        room.members.remove(player.getUUID());
        room.perms.remove(player.getUUID());
        clearApprovalsForHost(room, player.getUUID());
        invalidateApprovalsForRequester(room, player.getUUID());
        NanaMusicPlayer.LOGGER.info("[room] {} left {} ({} members left)",
                player.getGameProfile().getName(), room.name, room.members.size());

        if (room.members.isEmpty()) {
            ROOMS.remove(room.id);
            clearRequestsForRoom(room);
            NanaMusicPlayer.LOGGER.info("[room] room {} dissolved (empty)", room.name);
            broadcastRooms();
            return;
        }
        if (wasHost) {
            // 临时交接：原房主可在宽限期内恢复房主身份。
            // 当前播放会由新房主客户端继续，不在这里清零播放状态。
            UUID successor = room.members.keySet().iterator().next();
            room.hostId = successor;
            room.provisionalHost = true;
            room.previousHostId = player.getUUID();
            room.hostGraceUntil = System.currentTimeMillis() + HOST_GRACE_MS;
            room.perms.put(successor, Perms.HOST);
            NanaMusicPlayer.LOGGER.info("[room] {} is now the provisional host of {}",
                    room.members.get(successor), room.name);
            ServerPlayer newHost = online(room.server, successor);
            if (newHost != null) {
                notice(newHost, "房主变更",
                        "你已成为房间「" + room.name + "」的临时房主（10 分钟后转正）");
            }
        }
        broadcastRooms();
        sendRoomInfo(room);
    }

    private static void cleanupIfEmpty(Room room) {
        if (room.members.isEmpty()) {
            ROOMS.remove(room.id);
            clearRequestsForRoom(room);
            broadcastRooms();
        }
    }

    /** 房主变更/离开时清理旧房主待审批的加歌/删歌与加入申请，并通知旧房主客户端关闭对应卡片。 */
    private static void clearApprovalsForHost(Room room, UUID hostId) {
        for (PendingSongApproval request : List.copyOf(SONG_APPROVALS.values())) {
            if (request.hostId().equals(hostId) && SONG_APPROVALS.remove(request.id(), request)) {
                invalidateRequest(online(room.server, request.hostId()), request.id());
            }
        }
        for (PendingJoinRequest request : List.copyOf(JOIN_REQUESTS.values())) {
            if (request.roomId().equals(room.id) && request.hostId().equals(hostId)
                    && JOIN_REQUESTS.remove(request.id(), request)) {
                invalidateRequest(online(room.server, request.hostId()), request.id());
            }
        }
    }

    /** 成员离房/被踢时，其提出的待审批加歌/删歌请求立即失效。 */
    private static void invalidateApprovalsForRequester(Room room, UUID requesterId) {
        for (PendingSongApproval request : List.copyOf(SONG_APPROVALS.values())) {
            if (request.roomId().equals(room.id) && request.requesterId().equals(requesterId)
                    && SONG_APPROVALS.remove(request.id(), request)) {
                invalidateRequest(online(room.server, request.hostId()), request.id());
            }
        }
    }

    /** 玩家进入其他房间后，此前收到的所有房间邀请立即失效。 */
    private static void clearInvitesForTarget(MinecraftServer server, UUID targetId) {
        for (PendingInvite invite : List.copyOf(INVITES.values())) {
            if (invite.targetId().equals(targetId) && INVITES.remove(invite.id(), invite)) {
                invalidateRequest(online(server, targetId), invite.id());
            }
        }
    }

    /** 房间解散时清理该房间所有待处理请求，并通知持有请求卡片的客户端。 */
    private static void clearRequestsForRoom(Room room) {
        for (PendingInvite invite : List.copyOf(INVITES.values())) {
            if (invite.roomId().equals(room.id) && INVITES.remove(invite.id(), invite)) {
                invalidateRequest(online(room.server, invite.targetId()), invite.id());
            }
        }
        for (PendingSongApproval request : List.copyOf(SONG_APPROVALS.values())) {
            if (request.roomId().equals(room.id) && SONG_APPROVALS.remove(request.id(), request)) {
                invalidateRequest(online(room.server, request.hostId()), request.id());
            }
        }
        clearJoinRequestsForRoom(room);
    }

    private static void clearJoinRequestsForRoom(Room room) {
        for (PendingJoinRequest request : List.copyOf(JOIN_REQUESTS.values())) {
            if (request.roomId().equals(room.id)
                    && JOIN_REQUESTS.remove(request.id(), request)) {
                invalidateRequest(online(room.server, request.hostId()), request.id());
            }
        }
    }

    private static void clearJoinRequestsForRequester(MinecraftServer server, UUID requesterId) {
        for (PendingJoinRequest request : List.copyOf(JOIN_REQUESTS.values())) {
            if (request.requesterId().equals(requesterId)
                    && JOIN_REQUESTS.remove(request.id(), request)) {
                invalidateRequest(online(server, request.hostId()), request.id());
            }
        }
    }

    private static void invalidateRequest(ServerPlayer player, UUID requestId) {
        if (player != null) {
            PacketDistributor.sendToPlayer(player, new Payloads.RoomRequestInvalidated(requestId));
        }
    }

    private static Room roomOf(UUID playerId) {
        for (Room room : ROOMS.values()) {
            if (room.members.containsKey(playerId)) {
                return room;
            }
        }
        return null;
    }

    private static List<Payloads.RoomSummary> summaries() {
        List<Payloads.RoomSummary> list = new ArrayList<>();
        for (Room room : ROOMS.values()) {
            list.add(new Payloads.RoomSummary(room.id, room.name, room.hostId,
                    nameOf(room, room.hostId), room.members.size()));
        }
        list.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        return list;
    }

    private static String nameOf(Room room, UUID playerId) {
        String name = room.members.get(playerId);
        return name == null ? "" : name;
    }

    private static String hostName(Room room) {
        ServerPlayer host = online(room.server, room.hostId);
        return host != null ? host.getGameProfile().getName() : nameOf(room, room.hostId);
    }

    private static Payloads.RoomInfo roomInfo(Room room) {
        return new Payloads.RoomInfo(room.id, room.name, room.hostId, hostName(room),
                room.provisionalHost, room.approveSongAdds, entries(room));
    }

    private static void broadcastRooms() {
        PacketDistributor.sendToAllPlayers(new Payloads.RoomList(summaries()));
    }

    private static void sendRoomSongs(Room room) {
        Payloads.RoomSongs songs = new Payloads.RoomSongs(room.id, List.copyOf(room.songs));
        for (UUID member : room.members.keySet()) {
            ServerPlayer online = online(room.server, member);
            if (online != null) {
                PacketDistributor.sendToPlayer(online, songs);
            }
        }
    }

    private static void sendRoomInfo(Room room) {
        // RoomInfo 必须先到：客户端要先确认自己仍是该房间成员，才会接收随后的 RoomSongs。
        Payloads.RoomInfo info = roomInfo(room);
        for (UUID member : room.members.keySet()) {
            ServerPlayer online = online(room.server, member);
            if (online != null) {
                PacketDistributor.sendToPlayer(online, info);
            }
        }
        sendRoomSongs(room);
    }

    private static void sendEmptyRoomInfo(Room room) {
        Payloads.RoomInfo info = new Payloads.RoomInfo(room.id, room.name, room.hostId,
                hostName(room), false, room.approveSongAdds, List.of());
        for (ServerPlayer player : room.server.getPlayerList().getPlayers()) {
            PacketDistributor.sendToPlayer(player, info);
        }
    }

    /** 告诉一名已被移出房间的玩家：他不再属于该房间。 */
    private static void sendRemovedRoomInfo(Room room, ServerPlayer target) {
        PacketDistributor.sendToPlayer(target, new Payloads.RoomInfo(room.id, room.name,
                room.hostId, hostName(room), false, room.approveSongAdds, List.of()));
    }

    private static List<Payloads.MemberEntry> entries(Room room) {
        List<Payloads.MemberEntry> entries = new ArrayList<>(room.members.size());
        for (Map.Entry<UUID, String> member : room.members.entrySet()) {
            Perms perms = room.perms.getOrDefault(member.getKey(), Perms.MEMBER);
            entries.add(new Payloads.MemberEntry(member.getKey(), member.getValue(),
                    perms.addSongs(), perms.playPause(), perms.prevNext(), perms.seek(),
                    member.getKey().equals(room.hostId), statusOf(member.getKey())));
        }
        return entries;
    }

    /** 只允许 QQ 音乐 CDN 的 http/https 音频链接，拒绝任意主机和带凭据的 URL。 */
    private static boolean isValidRoomAudioUrl(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_URL_LENGTH) {
            return false;
        }
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) {
                return false;
            }
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
                return false;
            }
            if (uri.getUserInfo() != null) {
                return false;
            }
            String lowerHost = host.toLowerCase(Locale.ROOT);
            return lowerHost.equals("qq.com") || lowerHost.endsWith(".qq.com");
        } catch (URISyntaxException error) {
            return false;
        }
    }

    private static ServerPlayer online(MinecraftServer server, UUID playerId) {
        return server == null ? null : server.getPlayerList().getPlayer(playerId);
    }

    private static ServerPlayer serverPlayer(IPayloadContext context) {
        return context.player() instanceof ServerPlayer player ? player : null;
    }

    private static void notice(ServerPlayer player, String title, String message) {
        PacketDistributor.sendToPlayer(player, new Payloads.Notice(
                title == null || title.isBlank() ? "通知" : title, message));
    }
}

package com.nana.musicplayer.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 音乐房间与歌曲分享功能使用的全部网络数据包（payload）。
 *
 * <p>手写编解码器让协议保持显式；每个数据包只携带基础数据
 * （UUID、字符串、布尔、枚举、整数及其列表）。</p>
 */
public final class Payloads {
    private Payloads() {
    }

    private static final String NS = "nanamusicplayer";

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(NS, path);
    }

    // ------------------------------------------------------------------ 共享记录

    /** 房间中的一名玩家及其播放权限。 */
    public record MemberEntry(UUID id, String name, boolean addSongs, boolean playPause,
                              boolean prevNext, boolean seek, boolean host, int status) {
        /** 0 = 未知（无客户端 / 未上报），1 = 未登录，2 = VIP，3 = SVIP。 */
        public static final int STATUS_NONE = 0;
        public static final int STATUS_LOGGED_OUT = 1;
        public static final int STATUS_VIP = 2;
        public static final int STATUS_SVIP = 3;

        public MemberEntry withHost(boolean isHost) {
            return new MemberEntry(id, name, addSongs, playPause, prevNext, seek, isHost, status);
        }
    }

    /** 房间共享歌单中的一首歌曲。 */
    public record RoomSongEntry(String mid, String title, String artist, String album,
                                String cover, int durationSeconds, boolean vipOnly) {
    }

    /** 一个可接收分享的在线 Mod 玩家（供「分享给玩家」列表使用）。 */
    public record ShareTarget(UUID id, String name, int status) {
    }

    /** 房间大厅中展示的摘要。 */
    public record RoomSummary(UUID id, String name, UUID hostId, String hostName, int memberCount) {
    }

    /** 房间成员要求其他成员执行的播放操作。 */
    public enum PlaybackAction {
        PLAY, PAUSE, RESUME, NEXT, PREV, SEEK, STOP
    }

    // ------------------------------------------------------------------ 客户端 -> 服务端

    /** 创建房间；发送者成为房主。 */
    public record CreateRoom(String name) implements CustomPacketPayload {
        public static final Type<CreateRoom> TYPE = new Type<>(id("create_room"));
        public static final StreamCodec<FriendlyByteBuf, CreateRoom> CODEC = StreamCodec.of(
                (buf, packet) -> writeString(buf, packet.name()),
                buf -> new CreateRoom(readString(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 申请加入房间。 */
    public record JoinRoom(UUID roomId) implements CustomPacketPayload {
        public static final Type<JoinRoom> TYPE = new Type<>(id("join_room"));
        public static final StreamCodec<FriendlyByteBuf, JoinRoom> CODEC = StreamCodec.of(
                (buf, packet) -> buf.writeUUID(packet.roomId()),
                buf -> new JoinRoom(buf.readUUID()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 离开玩家当前所在的房间。 */
    public record LeaveRoom() implements CustomPacketPayload {
        public static final Type<LeaveRoom> TYPE = new Type<>(id("leave_room"));
        public static final StreamCodec<FriendlyByteBuf, LeaveRoom> CODEC = StreamCodec.of(
                (buf, packet) -> {
                },
                buf -> new LeaveRoom());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 仅房主可用：重命名房间（与创建时相同，按显示宽度限制为 10 个单位）。 */
    public record RenameRoom(UUID roomId, String name) implements CustomPacketPayload {
        public static final Type<RenameRoom> TYPE = new Type<>(id("rename_room"));
        public static final StreamCodec<FriendlyByteBuf, RenameRoom> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    writeString(buf, packet.name());
                },
                buf -> new RenameRoom(buf.readUUID(), readString(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 仅房主可用：删除房间。 */
    public record DeleteRoom(UUID roomId) implements CustomPacketPayload {
        public static final Type<DeleteRoom> TYPE = new Type<>(id("delete_room"));
        public static final StreamCodec<FriendlyByteBuf, DeleteRoom> CODEC = StreamCodec.of(
                (buf, packet) -> buf.writeUUID(packet.roomId()),
                buf -> new DeleteRoom(buf.readUUID()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 仅房主可用：踢出成员。 */
    public record KickMember(UUID roomId, UUID target) implements CustomPacketPayload {
        public static final Type<KickMember> TYPE = new Type<>(id("kick_member"));
        public static final StreamCodec<FriendlyByteBuf, KickMember> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    buf.writeUUID(packet.target());
                },
                buf -> new KickMember(buf.readUUID(), buf.readUUID()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 仅房主可用：将房主转交给另一名成员。 */
    public record TransferHost(UUID roomId, UUID target) implements CustomPacketPayload {
        public static final Type<TransferHost> TYPE = new Type<>(id("transfer_host"));
        public static final StreamCodec<FriendlyByteBuf, TransferHost> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    buf.writeUUID(packet.target());
                },
                buf -> new TransferHost(buf.readUUID(), buf.readUUID()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 仅房主可用：请求服务端向选中的玩家发送房间邀请。 */
    public record InviteMembers(UUID roomId, List<UUID> targets) implements CustomPacketPayload {
        public static final Type<InviteMembers> TYPE = new Type<>(id("invite_members"));
        public static final StreamCodec<FriendlyByteBuf, InviteMembers> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    writeUuids(buf, packet.targets());
                },
                buf -> new InviteMembers(buf.readUUID(), readUuids(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 被邀请玩家同意或拒绝房间邀请。 */
    public record RoomInviteResponse(UUID requestId, boolean accept) implements CustomPacketPayload {
        public static final Type<RoomInviteResponse> TYPE = new Type<>(id("room_invite_response"));
        public static final StreamCodec<FriendlyByteBuf, RoomInviteResponse> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.requestId());
                    buf.writeBoolean(packet.accept());
                },
                buf -> new RoomInviteResponse(buf.readUUID(), buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 房主同意或拒绝一条加入房间申请。 */
    public record RoomJoinApprovalResponse(UUID requestId, boolean accept)
            implements CustomPacketPayload {
        public static final Type<RoomJoinApprovalResponse> TYPE =
                new Type<>(id("room_join_approval_response"));
        public static final StreamCodec<FriendlyByteBuf, RoomJoinApprovalResponse> CODEC =
                StreamCodec.of(
                        (buf, packet) -> {
                            buf.writeUUID(packet.requestId());
                            buf.writeBoolean(packet.accept());
                        },
                        buf -> new RoomJoinApprovalResponse(buf.readUUID(), buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 房主同意或拒绝一条添加/删除歌曲审批请求。 */
    public record RoomSongApprovalResponse(UUID requestId, boolean accept)
            implements CustomPacketPayload {
        public static final Type<RoomSongApprovalResponse> TYPE =
                new Type<>(id("room_song_approval_response"));
        public static final StreamCodec<FriendlyByteBuf, RoomSongApprovalResponse> CODEC =
                StreamCodec.of(
                        (buf, packet) -> {
                            buf.writeUUID(packet.requestId());
                            buf.writeBoolean(packet.accept());
                        },
                        buf -> new RoomSongApprovalResponse(buf.readUUID(), buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 仅房主可用：切换成员的歌曲添加/删除是否需要房主审批。 */
    public record SetRoomApproval(UUID roomId, boolean approveSongAdds)
            implements CustomPacketPayload {
        public static final Type<SetRoomApproval> TYPE = new Type<>(id("set_room_approval"));
        public static final StreamCodec<FriendlyByteBuf, SetRoomApproval> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    buf.writeBoolean(packet.approveSongAdds());
                },
                buf -> new SetRoomApproval(buf.readUUID(), buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 仅房主可用：修改一名成员的权限。 */
    public record SetPerms(UUID roomId, UUID memberId, boolean addSongs, boolean playPause,
                           boolean prevNext, boolean seek) implements CustomPacketPayload {
        public static final Type<SetPerms> TYPE = new Type<>(id("set_perms"));
        public static final StreamCodec<FriendlyByteBuf, SetPerms> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    buf.writeUUID(packet.memberId());
                    buf.writeBoolean(packet.addSongs());
                    buf.writeBoolean(packet.playPause());
                    buf.writeBoolean(packet.prevNext());
                    buf.writeBoolean(packet.seek());
                },
                buf -> new SetPerms(buf.readUUID(), buf.readUUID(), buf.readBoolean(),
                        buf.readBoolean(), buf.readBoolean(), buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 房主收到一条玩家申请加入房间的请求。 */
    public record RoomJoinRequest(UUID requestId, UUID roomId, String roomName,
                                  String requesterName) implements CustomPacketPayload {
        public static final Type<RoomJoinRequest> TYPE = new Type<>(id("room_join_request"));
        public static final StreamCodec<FriendlyByteBuf, RoomJoinRequest> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.requestId());
                    buf.writeUUID(packet.roomId());
                    writeString(buf, packet.roomName());
                    writeString(buf, packet.requesterName());
                },
                buf -> new RoomJoinRequest(buf.readUUID(), buf.readUUID(),
                        readString(buf), readString(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 房主处理加入申请后的结果，用于更新房主自己的消息卡片。 */
    public record RoomJoinResult(UUID requestId, boolean accepted, boolean success, String message)
            implements CustomPacketPayload {
        public static final Type<RoomJoinResult> TYPE = new Type<>(id("room_join_result"));
        public static final StreamCodec<FriendlyByteBuf, RoomJoinResult> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.requestId());
                    buf.writeBoolean(packet.accepted());
                    buf.writeBoolean(packet.success());
                    writeString(buf, packet.message());
                },
                buf -> new RoomJoinResult(buf.readUUID(), buf.readBoolean(),
                        buf.readBoolean(), readString(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * 成员向房间歌单中添加歌曲。
     * {@code afterMid} 为空时追加到末尾；非空时插到该歌曲紧后面（用于“添加到播放队列”）。
     */
    public record AddRoomSong(UUID roomId, RoomSongEntry song, String afterMid)
            implements CustomPacketPayload {
        public AddRoomSong {
            afterMid = afterMid == null ? "" : afterMid;
        }

        public static final Type<AddRoomSong> TYPE = new Type<>(id("add_room_song"));
        public static final StreamCodec<FriendlyByteBuf, AddRoomSong> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    writeSong(buf, packet.song());
                    buf.writeUtf(packet.afterMid());
                },
                buf -> new AddRoomSong(buf.readUUID(), readSong(buf), buf.readUtf()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 成员请求从房间歌单中删除歌曲（可能需要房主审批）。 */
    public record RemoveRoomSong(UUID roomId, String mid) implements CustomPacketPayload {
        public static final Type<RemoveRoomSong> TYPE = new Type<>(id("remove_room_song"));
        public static final StreamCodec<FriendlyByteBuf, RemoveRoomSong> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    writeString(buf, packet.mid());
                },
                buf -> new RemoveRoomSong(buf.readUUID(), readString(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 客户端上报是否已登录以及会员类型。 */
    public record ReportStatus(int status) implements CustomPacketPayload {
        public static final Type<ReportStatus> TYPE = new Type<>(id("report_status"));
        public static final StreamCodec<FriendlyByteBuf, ReportStatus> CODEC = StreamCodec.of(
                (buf, packet) -> buf.writeVarInt(packet.status()),
                buf -> new ReportStatus(buf.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 请求当前服务器的玩家列表（用于邀请卡片）。 */
    public record RequestPlayers() implements CustomPacketPayload {
        public static final Type<RequestPlayers> TYPE = new Type<>(id("request_players"));
        public static final StreamCodec<FriendlyByteBuf, RequestPlayers> CODEC = StreamCodec.of(
                (buf, packet) -> {
                },
                buf -> new RequestPlayers());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 请求可接收歌曲分享的在线 Mod 玩家列表。 */
    public record RequestSharePlayers() implements CustomPacketPayload {
        public static final Type<RequestSharePlayers> TYPE = new Type<>(id("request_share_players"));
        public static final StreamCodec<FriendlyByteBuf, RequestSharePlayers> CODEC = StreamCodec.of(
                (buf, packet) -> {
                },
                buf -> new RequestSharePlayers());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 把歌曲分享给某个指定玩家。 */
    public record ShareSongToPlayer(UUID target, RoomSongEntry song) implements CustomPacketPayload {
        public static final Type<ShareSongToPlayer> TYPE = new Type<>(id("share_song_player"));
        public static final StreamCodec<FriendlyByteBuf, ShareSongToPlayer> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.target());
                    writeSong(buf, packet.song());
                },
                buf -> new ShareSongToPlayer(buf.readUUID(), readSong(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 把歌曲分享给服务器上所有在线 Mod 玩家。 */
    public record ShareSongToServer(RoomSongEntry song) implements CustomPacketPayload {
        public static final Type<ShareSongToServer> TYPE = new Type<>(id("share_song_server"));
        public static final StreamCodec<FriendlyByteBuf, ShareSongToServer> CODEC = StreamCodec.of(
                (buf, packet) -> writeSong(buf, packet.song()),
                buf -> new ShareSongToServer(readSong(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 请求房间列表（大厅）。 */
    public record RequestRooms() implements CustomPacketPayload {
        public static final Type<RequestRooms> TYPE = new Type<>(id("request_rooms"));
        public static final StreamCodec<FriendlyByteBuf, RequestRooms> CODEC = StreamCodec.of(
                (buf, packet) -> {
                },
                buf -> new RequestRooms());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 查看房间信息但不加入。 */
    public record RequestRoomInfo(UUID roomId) implements CustomPacketPayload {
        public static final Type<RequestRoomInfo> TYPE = new Type<>(id("request_room_info"));
        public static final StreamCodec<FriendlyByteBuf, RequestRoomInfo> CODEC = StreamCodec.of(
                (buf, packet) -> buf.writeUUID(packet.roomId()),
                buf -> new RequestRoomInfo(buf.readUUID()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 成员请求房间跟随自己的播放操作。 */
    public record RoomPlayback(UUID roomId, String from, PlaybackAction action, String mid,
                               String title, String artist, String album, String cover,
                               int durationSeconds, String url, long positionMs, boolean vipOnly)
            implements CustomPacketPayload {
        public static final Type<RoomPlayback> TYPE = new Type<>(id("room_playback"));
        public static final StreamCodec<FriendlyByteBuf, RoomPlayback> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    writeString(buf, packet.from());
                    buf.writeEnum(packet.action());
                    writeString(buf, packet.mid());
                    writeString(buf, packet.title());
                    writeString(buf, packet.artist());
                    writeString(buf, packet.album());
                    writeString(buf, packet.cover());
                    buf.writeVarInt(packet.durationSeconds());
                    writeString(buf, packet.url());
                    buf.writeVarLong(packet.positionMs());
                    buf.writeBoolean(packet.vipOnly());
                },
                buf -> new RoomPlayback(buf.readUUID(), readString(buf), buf.readEnum(PlaybackAction.class),
                        readString(buf), readString(buf), readString(buf), readString(buf),
                        readString(buf), buf.readVarInt(), readString(buf), buf.readVarLong(),
                        buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 新入房成员向服务端查询当前房间正在播放的歌曲及进度。 */
    public record RequestRoomPlayback(UUID roomId) implements CustomPacketPayload {
        public static final Type<RequestRoomPlayback> TYPE = new Type<>(id("request_room_playback"));
        public static final StreamCodec<FriendlyByteBuf, RequestRoomPlayback> CODEC = StreamCodec.of(
                (buf, packet) -> buf.writeUUID(packet.roomId()),
                buf -> new RequestRoomPlayback(buf.readUUID()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    // ------------------------------------------------------------------ 服务端 -> 客户端

    /** 完整的大厅房间列表。 */
    public record RoomList(List<RoomSummary> rooms) implements CustomPacketPayload {
        public static final Type<RoomList> TYPE = new Type<>(id("room_list"));
        public static final StreamCodec<FriendlyByteBuf, RoomList> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeVarInt(packet.rooms().size());
                    for (RoomSummary room : packet.rooms()) {
                        buf.writeUUID(room.id());
                        writeString(buf, room.name());
                        buf.writeUUID(room.hostId());
                        writeString(buf, room.hostName());
                        buf.writeVarInt(room.memberCount());
                    }
                },
                buf -> {
                    int size = buf.readVarInt();
                    List<RoomSummary> rooms = new ArrayList<>(size);
                    for (int i = 0; i < size; i++) {
                        rooms.add(new RoomSummary(buf.readUUID(), readString(buf), buf.readUUID(),
                                readString(buf), buf.readVarInt()));
                    }
                    return new RoomList(rooms);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 单个房间的状态（成员、权限、房主），发送给房间内的所有人。 */
    public record RoomInfo(UUID roomId, String name, UUID hostId, String hostName,
                           boolean provisionalHost, boolean approveSongAdds,
                           List<MemberEntry> members)
            implements CustomPacketPayload {
        public static final Type<RoomInfo> TYPE = new Type<>(id("room_info"));
        public static final StreamCodec<FriendlyByteBuf, RoomInfo> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    writeString(buf, packet.name());
                    buf.writeUUID(packet.hostId());
                    writeString(buf, packet.hostName());
                    buf.writeBoolean(packet.provisionalHost());
                    buf.writeBoolean(packet.approveSongAdds());
                    buf.writeVarInt(packet.members().size());
                    for (MemberEntry member : packet.members()) {
                        buf.writeUUID(member.id());
                        writeString(buf, member.name());
                        buf.writeBoolean(member.addSongs());
                        buf.writeBoolean(member.playPause());
                        buf.writeBoolean(member.prevNext());
                        buf.writeBoolean(member.seek());
                        buf.writeBoolean(member.host());
                        buf.writeVarInt(member.status());
                    }
                },
                buf -> {
                    UUID roomId = buf.readUUID();
                    String name = readString(buf);
                    UUID hostId = buf.readUUID();
                    String hostName = readString(buf);
                    boolean provisional = buf.readBoolean();
                    boolean approveSongAdds = buf.readBoolean();
                    int size = buf.readVarInt();
                    List<MemberEntry> members = new ArrayList<>(size);
                    for (int i = 0; i < size; i++) {
                        members.add(new MemberEntry(buf.readUUID(), readString(buf), buf.readBoolean(),
                                buf.readBoolean(), buf.readBoolean(), buf.readBoolean(),
                                buf.readBoolean(), buf.readVarInt()));
                    }
                    return new RoomInfo(roomId, name, hostId, hostName, provisional,
                            approveSongAdds, members);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 发给被邀请玩家的房间邀请请求。 */
    public record RoomInvite(UUID requestId, UUID roomId, String roomName, String inviterName,
                             String inviteeName, long expiresAt) implements CustomPacketPayload {
        public static final Type<RoomInvite> TYPE = new Type<>(id("room_invite"));
        public static final StreamCodec<FriendlyByteBuf, RoomInvite> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.requestId());
                    buf.writeUUID(packet.roomId());
                    writeString(buf, packet.roomName());
                    writeString(buf, packet.inviterName());
                    writeString(buf, packet.inviteeName());
                    buf.writeLong(packet.expiresAt());
                },
                buf -> new RoomInvite(buf.readUUID(), buf.readUUID(), readString(buf),
                        readString(buf), readString(buf), buf.readLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 房间邀请处理结果，用于更新消息卡片状态。 */
    public record RoomInviteResult(UUID requestId, boolean accepted, boolean success,
                                   String message) implements CustomPacketPayload {
        public static final Type<RoomInviteResult> TYPE = new Type<>(id("room_invite_result"));
        public static final StreamCodec<FriendlyByteBuf, RoomInviteResult> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.requestId());
                    buf.writeBoolean(packet.accepted());
                    buf.writeBoolean(packet.success());
                    writeString(buf, packet.message());
                },
                buf -> new RoomInviteResult(buf.readUUID(), buf.readBoolean(),
                        buf.readBoolean(), readString(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 发给房主的添加/删除歌曲审批请求。 */
    public record RoomSongApproval(UUID requestId, UUID roomId, String roomName,
                                   String requesterName, RoomSongEntry song, boolean removal)
            implements CustomPacketPayload {
        public static final Type<RoomSongApproval> TYPE = new Type<>(id("room_song_approval"));
        public static final StreamCodec<FriendlyByteBuf, RoomSongApproval> CODEC =
                StreamCodec.of(
                        (buf, packet) -> {
                            buf.writeUUID(packet.requestId());
                            buf.writeUUID(packet.roomId());
                            writeString(buf, packet.roomName());
                            writeString(buf, packet.requesterName());
                            writeSong(buf, packet.song());
                            buf.writeBoolean(packet.removal());
                        },
                        buf -> new RoomSongApproval(buf.readUUID(), buf.readUUID(),
                                readString(buf), readString(buf), readSong(buf),
                                buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 添加/删除歌曲审批结果，用于更新房主消息卡片状态。 */
    public record RoomSongApprovalResult(UUID requestId, boolean accepted, boolean success,
                                         String message) implements CustomPacketPayload {
        public static final Type<RoomSongApprovalResult> TYPE =
                new Type<>(id("room_song_approval_result"));
        public static final StreamCodec<FriendlyByteBuf, RoomSongApprovalResult> CODEC =
                StreamCodec.of(
                        (buf, packet) -> {
                            buf.writeUUID(packet.requestId());
                            buf.writeBoolean(packet.accepted());
                            buf.writeBoolean(packet.success());
                            writeString(buf, packet.message());
                        },
                        buf -> new RoomSongApprovalResult(buf.readUUID(), buf.readBoolean(),
                                buf.readBoolean(), readString(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 邀请卡片使用的在线玩家列表。 */
    public record PlayerList(List<MemberEntry> players) implements CustomPacketPayload {
        public static final Type<PlayerList> TYPE = new Type<>(id("player_list"));
        public static final StreamCodec<FriendlyByteBuf, PlayerList> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeVarInt(packet.players().size());
                    for (MemberEntry member : packet.players()) {
                        buf.writeUUID(member.id());
                        writeString(buf, member.name());
                        buf.writeVarInt(member.status());
                    }
                },
                buf -> {
                    int size = buf.readVarInt();
                    List<MemberEntry> players = new ArrayList<>(size);
                    for (int i = 0; i < size; i++) {
                        players.add(new MemberEntry(buf.readUUID(), readString(buf),
                                false, false, false, false, false, buf.readVarInt()));
                    }
                    return new PlayerList(players);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 房间共享歌单已发生变化。 */
    public record RoomSongs(UUID roomId, List<RoomSongEntry> songs) implements CustomPacketPayload {
        public static final Type<RoomSongs> TYPE = new Type<>(id("room_songs"));
        public static final StreamCodec<FriendlyByteBuf, RoomSongs> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    buf.writeVarInt(packet.songs().size());
                    for (RoomSongEntry song : packet.songs()) {
                        writeSong(buf, song);
                    }
                },
                buf -> {
                    UUID roomId = buf.readUUID();
                    int size = buf.readVarInt();
                    List<RoomSongEntry> songs = new ArrayList<>(size);
                    for (int i = 0; i < size; i++) {
                        songs.add(readSong(buf));
                    }
                    return new RoomSongs(roomId, songs);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 转发给房间内其他成员的播放指令。 */
    public record RoomPlaybackEvent(UUID roomId, String from, PlaybackAction action, String mid,
                                    String title, String artist, String album, String cover,
                                    int durationSeconds, String url, long positionMs,
                                    boolean vipOnly)
            implements CustomPacketPayload {
        public static final Type<RoomPlaybackEvent> TYPE = new Type<>(id("room_playback_event"));
        public static final StreamCodec<FriendlyByteBuf, RoomPlaybackEvent> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.roomId());
                    writeString(buf, packet.from());
                    buf.writeEnum(packet.action());
                    writeString(buf, packet.mid());
                    writeString(buf, packet.title());
                    writeString(buf, packet.artist());
                    writeString(buf, packet.album());
                    writeString(buf, packet.cover());
                    buf.writeVarInt(packet.durationSeconds());
                    writeString(buf, packet.url());
                    buf.writeVarLong(packet.positionMs());
                    buf.writeBoolean(packet.vipOnly());
                },
                buf -> new RoomPlaybackEvent(buf.readUUID(), readString(buf),
                        buf.readEnum(PlaybackAction.class), readString(buf), readString(buf),
                        readString(buf), readString(buf), readString(buf), buf.readVarInt(),
                        readString(buf), buf.readVarLong(), buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 服务端通知：某条房间邀请/歌曲审批已因成员离房、换房或房主变更而失效。 */
    public record RoomRequestInvalidated(UUID requestId) implements CustomPacketPayload {
        public static final Type<RoomRequestInvalidated> TYPE =
                new Type<>(id("room_request_invalidated"));
        public static final StreamCodec<FriendlyByteBuf, RoomRequestInvalidated> CODEC =
                StreamCodec.of(
                        (buf, packet) -> buf.writeUUID(packet.requestId()),
                        buf -> new RoomRequestInvalidated(buf.readUUID()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 可接收歌曲分享的在线 Mod 玩家列表（不含请求者自己）。 */
    public record SharePlayerList(List<ShareTarget> players) implements CustomPacketPayload {
        public static final Type<SharePlayerList> TYPE = new Type<>(id("share_player_list"));
        public static final StreamCodec<FriendlyByteBuf, SharePlayerList> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeVarInt(packet.players().size());
                    for (ShareTarget player : packet.players()) {
                        buf.writeUUID(player.id());
                        writeString(buf, player.name());
                        buf.writeVarInt(player.status());
                    }
                },
                buf -> {
                    int size = buf.readVarInt();
                    List<ShareTarget> players = new ArrayList<>(size);
                    for (int i = 0; i < size; i++) {
                        players.add(new ShareTarget(buf.readUUID(), readString(buf),
                                buf.readVarInt()));
                    }
                    return new SharePlayerList(players);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * 一条歌曲分享消息。{@code serverWide} 表示来自「分享到服务器」；
     * {@code fromSelf} 仅用于广播回送给发送者自己的那一份。
     */
    public record SongShare(String fromName, RoomSongEntry song, boolean serverWide,
                            boolean fromSelf) implements CustomPacketPayload {
        public static final Type<SongShare> TYPE = new Type<>(id("song_share"));
        public static final StreamCodec<FriendlyByteBuf, SongShare> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    writeString(buf, packet.fromName());
                    writeSong(buf, packet.song());
                    buf.writeBoolean(packet.serverWide());
                    buf.writeBoolean(packet.fromSelf());
                },
                buf -> new SongShare(readString(buf), readSong(buf), buf.readBoolean(),
                        buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 定向分享的执行结果（只给发送者弹 Lumina 通知，不写入消息）。 */
    public record ShareResult(boolean success, String message) implements CustomPacketPayload {
        public static final Type<ShareResult> TYPE = new Type<>(id("share_result"));
        public static final StreamCodec<FriendlyByteBuf, ShareResult> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeBoolean(packet.success());
                    writeString(buf, packet.message());
                },
                buf -> new ShareResult(buf.readBoolean(), readString(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 服务端发送的小通知，在客户端以 Toast 显示。 */
    public record Notice(String title, String message) implements CustomPacketPayload {
        public static final Type<Notice> TYPE = new Type<>(id("notice"));
        public static final StreamCodec<FriendlyByteBuf, Notice> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    writeString(buf, packet.title());
                    writeString(buf, packet.message());
                },
                buf -> new Notice(readString(buf), readString(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    // ------------------------------------------------------------------ 编解码辅助方法

    private static void writeString(FriendlyByteBuf buf, String value) {
        buf.writeUtf(value == null ? "" : value);
    }

    private static String readString(FriendlyByteBuf buf) {
        return buf.readUtf();
    }

    private static void writeSong(FriendlyByteBuf buf, RoomSongEntry song) {
        writeString(buf, song.mid());
        writeString(buf, song.title());
        writeString(buf, song.artist());
        writeString(buf, song.album());
        writeString(buf, song.cover());
        buf.writeVarInt(song.durationSeconds());
        buf.writeBoolean(song.vipOnly());
    }

    private static RoomSongEntry readSong(FriendlyByteBuf buf) {
        return new RoomSongEntry(readString(buf), readString(buf), readString(buf),
                readString(buf), readString(buf), buf.readVarInt(), buf.readBoolean());
    }

    private static void writeUuids(FriendlyByteBuf buf, List<UUID> ids) {
        buf.writeVarInt(ids.size());
        for (UUID id : ids) {
            buf.writeUUID(id);
        }
    }

    private static List<UUID> readUuids(FriendlyByteBuf buf) {
        int size = buf.readVarInt();
        List<UUID> ids = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ids.add(buf.readUUID());
        }
        return ids;
    }
}

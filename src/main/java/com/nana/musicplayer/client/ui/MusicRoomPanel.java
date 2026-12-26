package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.anim.Easing;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.markup.Bindings;
import io.github.ssbaxys.lumina.markup.Markup;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.reactive.Signal;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.Shadow;
import io.github.ssbaxys.lumina.render.TextMetrics;
import io.github.ssbaxys.lumina.render.TextureRef;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.VirtualList;
import com.nana.musicplayer.network.Network;
import com.nana.musicplayer.network.Payloads;
import com.nana.musicplayer.util.TextWidthLimit;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 音乐房间：大厅列表、创建/改名房间卡片、房间内成员列表及相关设置卡片。
 *
 * <p>房间相关的 UI 逻辑集中在本类，不要放进 {@link PlayerWindow}。</p>
 */
public final class MusicRoomPanel {
    private static final float ROW_HEIGHT = 18f;
    private static final float ROW_FONT = 0.85f;
    private static final float MEMBER_FONT = 0.85f;
    private static final int TEXT_COLOR = 0xFF2A2321;
    private static final int MUTED_COLOR = 0xFF8A8F98;
    private static final int ROW_HOVER = 0x0A000000;
    private static final float ROW_RADIUS = 6f;
    private static final float ROW_GLASS_BLUR = 2f;
    /** 与 CSS box-shadow: 0px 0px 5px rgba(0, 0, 0, 0.05) 对应。 */
    private static final Shadow ROW_SHADOW = new Shadow(0f, 0f, 5f, 0f, 0x0D000000);
    /** VirtualList 默认按行内容区裁剪，留出阴影扩散的余量。 */
    private static final float ROW_SHADOW_MARGIN = 6f;

    /** 大厅列表中的一条房间项；hostId 是当前房主（房主可转让或由其他成员接任，不一定是创建者）。 */
    record RoomEntry(java.util.UUID id, String name, java.util.UUID hostId, int memberCount) {
        boolean isHost(java.util.UUID playerId) {
            return hostId != null && hostId.equals(playerId);
        }
    }

    /** 房间内的一行成员信息。 */
    record MemberInfo(String name, String skinTexture, java.util.UUID id, int status) {
    }

    /** 邀请列表中展示的一名服务器玩家。 */
    record OnlinePlayer(String name, java.util.UUID id, String skinTexture, int status) {
    }

    /** 一名房间成员的播放权限。 */
    record Perms(boolean addSongs, boolean playPause, boolean prevNext, boolean seek) {
        static final Perms NONE = new Perms(false, false, false, false);
    }

    private static final List<RoomEntry> ROOMS = new ArrayList<>();
    private static final List<MemberInfo> MEMBERS = new ArrayList<>();

    private static final Signal<Boolean> LOBBY = Signal.of(false);
    private static final Signal<Boolean> ROOM_OPEN = Signal.of(false);
    private static final Signal<Boolean> CREATE_OPEN = Signal.of(false);
    private static final Signal<Boolean> DELETE_OPEN = Signal.of(false);
    private static final Signal<String> NAME = Signal.of("");
    private static final Signal<Boolean> PERM_OPEN = Signal.of(false);
    private static final Signal<Boolean> INVITE_OPEN = Signal.of(false);
    private static final Signal<Boolean> ROOM_SETTINGS = Signal.of(false);
    private static final Signal<Boolean> LEAVE_OPEN = Signal.of(false);
    /** 当前查看的房间中，本地玩家不是成员时为 true。 */
    private static final Signal<Boolean> CAN_JOIN = Signal.of(false);
    /** 当前查看的房间中，本地玩家已经加入时为 true。 */
    private static final Signal<Boolean> IN_ROOM = Signal.of(false);
    private static final Signal<String> INVITE_QUERY = Signal.of("");
    private static final Signal<Boolean> PERM_ADD_SONGS = Signal.of(false);
    private static final Signal<Boolean> PERM_PLAY_PAUSE = Signal.of(false);
    private static final Signal<Boolean> PERM_PREV_NEXT = Signal.of(false);
    private static final Signal<Boolean> PERM_SEEK = Signal.of(false);
    /** 房间级设置：成员加歌/删歌是否需要房主审批；开关不持久化，只保存在服务端内存中。 */
    private static final Signal<Boolean> ROOM_APPROVE_SONG_ADDS = Signal.of(true);

    private static VirtualList<RoomEntry> list;
    private static VirtualList<MemberInfo> memberList;
    private static VirtualList<OnlinePlayer> inviteList;
    private static final List<OnlinePlayer> ONLINE = new ArrayList<>();
    private static String lastInviteQuery = "";
    /** 邀请卡片中已勾选的玩家。 */
    private static final java.util.Set<java.util.UUID> INVITE_SELECTED = new java.util.HashSet<>();
    private static RoomEntry currentRoom;
    /** 关闭窗口时记住的页面：房间 ID、"lobby" 或 null（主页）。 */
    private static String PAGE_MEMORY;
    private static boolean SONGS_VIEW_MEMORY;
    /** 本地玩家所属的房间（浏览其他页面时仍保留）。 */
    private static java.util.UUID myRoomId;
    /** 本地玩家是否是 myRoomId 的房主；即使未查看房间页也为 true。 */
    private static boolean myRoomHost;
    private static MemberInfo menuMember;
    private static boolean closingCreate;
    /** 共用名称弹窗当前编辑现有房间，而不是创建新房间。 */
    private static boolean renameDialog;

    static {
        // 房间名的 10 字上限按中文 1 / 英文 0.5 计算，输入时实时截断、提交时再兜底。
        NAME.subscribe(value -> {
            String limited = TextWidthLimit.limit(value, 10f);
            if (!limited.equals(value == null ? "" : value)) {
                NAME.set(limited);
            }
        });
    }

    private MusicRoomPanel() {
    }

    // ------------------------------------------------------------------ 信号

    static Signal<Boolean> lobbyOpen() {
        return LOBBY;
    }

    static Signal<Boolean> roomOpen() {
        return ROOM_OPEN;
    }

    static Signal<Boolean> createOpen() {
        return CREATE_OPEN;
    }

    static Signal<Boolean> deleteOpen() {
        return DELETE_OPEN;
    }

    static Signal<Boolean> permOpen() {
        return PERM_OPEN;
    }

    static Signal<Boolean> inviteOpen() {
        return INVITE_OPEN;
    }

    static Signal<Boolean> roomSettingsOpen() {
        return ROOM_SETTINGS;
    }

    static Signal<Boolean> leaveOpen() {
        return LEAVE_OPEN;
    }

    /** 离开房间前的确认。 */
    static void askLeave() {
        LEAVE_OPEN.set(true);
        animateOpen("room-leave-confirm");
    }

    static void cancelLeave() {
        animateClose("room-leave-confirm", () -> LEAVE_OPEN.set(false));
    }

    static void confirmLeave() {
        animateClose("room-leave-confirm", () -> LEAVE_OPEN.set(false));
        leaveRoom();
    }

    /** 房主专属的设置卡：加歌/删歌审批开关与删除房间。 */
    static void openRoomSettings() {
        if (!isHost()) {
            return;
        }
        ROOM_SETTINGS.set(true);
        placeRoomSettings();
        animateOpen("room-settings-card");
    }

    static void closeRoomSettings() {
        animateClose("room-settings-card", () -> ROOM_SETTINGS.set(false));
    }

    /** 房间设置卡显示前先居中。 */
    private static void placeRoomSettings() {
        UiElement card = PlayerWindow.find("room-settings-card");
        if (card == null || card.parent() == null) {
            return;
        }
        UiElement parent = card.parent();
        if (parent.width() <= 0f || parent.height() <= 0f) {
            return;
        }
        card.measure(parent.width(), parent.height());
        float width = card.measuredWidth() > 0f ? card.measuredWidth() : 120f;
        float height = card.measuredHeight() > 0f ? card.measuredHeight() : 120f;
        var params = card.layoutParams();
        params.absolute = true;
        params.right = Float.NaN;
        params.bottom = Float.NaN;
        params.left = (parent.width() - width) / 2f;
        params.top = (parent.height() - height) / 2f;
        card.invalidateLayout();
    }

    static Signal<Boolean> canJoinRoom() {
        return CAN_JOIN;
    }

    static Signal<Boolean> inRoom() {
        return IN_ROOM;
    }

    static Signal<String> inviteQuery() {
        return INVITE_QUERY;
    }

    static Signal<Boolean> permAddSongs() {
        return PERM_ADD_SONGS;
    }

    static Signal<Boolean> permPlayPause() {
        return PERM_PLAY_PAUSE;
    }

    static Signal<Boolean> permPrevNext() {
        return PERM_PREV_NEXT;
    }

    static Signal<Boolean> permSeek() {
        return PERM_SEEK;
    }

    static Signal<Boolean> roomApproveSongAdds() {
        return ROOM_APPROVE_SONG_ADDS;
    }

    static Signal<String> roomName() {
        return NAME;
    }

    // ------------------------------------------------------------------ 服务端事件回调

    private static final Network.ClientHooks HOOKS = new Network.ClientHooks() {
        @Override
        public void onRoomList(List<Payloads.RoomSummary> rooms) {
            ROOMS.clear();
            for (Payloads.RoomSummary room : rooms) {
                ROOMS.add(new RoomEntry(room.id(), room.name(), room.hostId(), room.memberCount()));
            }
            if (currentRoom != null) {
                for (RoomEntry entry : ROOMS) {
                    if (entry.id().equals(currentRoom.id())) {
                        currentRoom = entry;
                        break;
                    }
                }
            }
            refreshList();
        }

        @Override
        public void onRoomInfo(Payloads.RoomInfo info) {
            boolean watched = currentRoom != null && currentRoom.id().equals(info.roomId());
            boolean me = info.members().stream().anyMatch(m -> m.id().equals(localPlayerId()));

            // 成员身份是全局的：即使停留在其他页面，加入（或创建）房间也会立即生效，
            // 权限和房间菜单马上可用。
            if (me) {
                boolean newRoom = myRoomId == null || !myRoomId.equals(info.roomId());
                boolean newHost = info.hostId().equals(localPlayerId());
                boolean hostChanged = myRoomId != null && myRoomHost != newHost;
                if (newRoom) {
                    ROOM_SONGS.clear();
                    leaveRoomSongsView();
                }
                if (newRoom || hostChanged) {
                    RoomBroadcaster.reset();
                }
                myRoomId = info.roomId();
                myRoomHost = newHost;
                ROOM_APPROVE_SONG_ADDS.set(info.approveSongAdds());
                info.members().stream()
                        .filter(m -> m.id().equals(localPlayerId()))
                        .findFirst()
                        .ifPresent(m -> {
                            myPerms = new Perms(m.addSongs(), m.playPause(), m.prevNext(), m.seek());
                            com.nana.musicplayer.NanaMusicPlayer.LOGGER.info(
                                    "[room] my perms: add={} play={} next={} seek={}",
                                    m.addSongs(), m.playPause(), m.prevNext(), m.seek());
                        });
                syncMemberPlaybackMode();
                if (!newHost && (newRoom || hostChanged)) {
                    // 新成员进房或旧房主降为队员后，查询服务端当前播放歌曲和进度。
                    PacketDistributor.sendToServer(new Payloads.RequestRoomPlayback(info.roomId()));
                }
            } else if (info.members().isEmpty() && myRoomId != null
                    && myRoomId.equals(info.roomId())) {
                // 玩家不在该房间时，房间已被解散或删除。
                myRoomId = null;
                myRoomHost = false;
                myPerms = Perms.NONE;
                ROOM_APPROVE_SONG_ADDS.set(true);
                IN_ROOM.set(false);
                CAN_JOIN.set(false);
                if (watched) {
                    ROOM_OPEN.set(false);
                    LOBBY.set(true);
                    currentRoom = null;
                    CURRENT_MEMBERS.clear();
                    refreshMembers();
                }
                ROOM_SONGS.clear();
                leaveRoomSongsView();
                RoomBroadcaster.reset();
                syncMemberPlaybackMode();
                return;
            } else if (watched && myRoomId != null && myRoomId.equals(info.roomId())) {
                // 正在查看房间时被移出房间（或房间被解散）。
                com.nana.musicplayer.NanaMusicPlayer.LOGGER.info("[room] removed from room -> back to lobby");
                ROOM_OPEN.set(false);
                LOBBY.set(true);
                currentRoom = null;
                myRoomId = null;
                myRoomHost = false;
                myPerms = Perms.NONE;
                ROOM_APPROVE_SONG_ADDS.set(true);
                CURRENT_MEMBERS.clear();
                refreshMembers();
                ROOM_SONGS.clear();
                leaveRoomSongsView();
                RoomBroadcaster.reset();
                syncMemberPlaybackMode();
                PacketDistributor.sendToServer(new Payloads.RequestRooms());
                return;
            }

            if (!watched) {
                return;   // 不是当前查看的房间：成员身份已在上方更新
            }

            CURRENT_MEMBERS.clear();
            ROOM_PERMS.clear();
            for (Payloads.MemberEntry member : info.members()) {
                CURRENT_MEMBERS.add(new MemberInfo(member.name(), skinOf(member.id()), member.id(),
                        member.status()));
                ROOM_PERMS.put(member.id(), new Perms(member.addSongs(), member.playPause(),
                        member.prevNext(), member.seek()));
            }
            // 同步这条房间项，房主相关的界面（如转让房主）才能立即刷新。
            currentRoom = new RoomEntry(info.roomId(), info.name(), info.hostId(), info.members().size());
            PlayerWindow.setText("room-title", info.name());
            if (Boolean.TRUE.equals(PERM_OPEN.peek()) && menuMember != null) {
                Perms live = ROOM_PERMS.get(menuMember.id());
                if (live != null) {
                    PERM_ADD_SONGS.set(live.addSongs());
                    PERM_PLAY_PAUSE.set(live.playPause());
                    PERM_PREV_NEXT.set(live.prevNext());
                    PERM_SEEK.set(live.seek());
                }
            }
            CAN_JOIN.set(!me);
            IN_ROOM.set(me);
            refreshMembers();
            refreshHostOnlyRoomControls();
        }

        @Override
        public void onPlayerList(List<Payloads.MemberEntry> players) {
            ONLINE.clear();
            for (Payloads.MemberEntry player : players) {
                ONLINE.add(new OnlinePlayer(player.name(), player.id(), skinOf(player.id()),
                        player.status()));
            }
            applyInviteFilter();
        }

        @Override
        public void onRoomSongs(Payloads.RoomSongs songs) {
            // 以成员身份而不是当前页面为准：浏览其他页面时新增的歌曲
            // 也必须更新到缓存列表。
            if (myRoomId == null || !myRoomId.equals(songs.roomId())) {
                return;
            }
            ROOM_SONGS.clear();
            for (Payloads.RoomSongEntry song : songs.songs()) {
                ROOM_SONGS.add(new com.nana.musicplayer.music.SongInfo(song.mid(), song.title(),
                        song.artist(), song.album(), song.durationSeconds(), song.cover(),
                        song.vipOnly()));
            }
            if (Boolean.TRUE.equals(ROOM_SONGS_VIEW.peek())) {
                PlayerWindow.showRoomSongs(ROOM_SONGS);
            }
            // 只要当前播放队列就是房间歌曲，就同步一次：
            // 新增/删除歌曲后，不用再点一次歌，next/previous 也能立刻看到新列表。
            var controller = com.nana.musicplayer.music.MusicLibrary.get().controller();
            if (controller.isRoomListener()) {
                controller.syncRoomQueue(ROOM_SONGS);
            } else if ("__room__".equals(controller.currentPlaylistId())) {
                controller.syncQueue("__room__", "房间歌曲", ROOM_SONGS);
            }
        }

        @Override
        public void onRoomPlayback(Payloads.RoomPlaybackEvent event) {
            RoomPlaybackSync.apply(event);
        }

        @Override
        public void onRoomInvite(Payloads.RoomInvite invite) {
            if (invite == null) {
                return;
            }
            String inviter = invite.inviterName() == null ? "" : invite.inviterName();
            String room = invite.roomName() == null ? "" : invite.roomName();
            String invitee = invite.inviteeName() == null ? localPlayerName() : invite.inviteeName();
            String id = invite.requestId() == null ? null : invite.requestId().toString();
            String roomId = invite.roomId() == null ? null : invite.roomId().toString();
            MessageCenter.addRoomInvite(id, roomId, room, inviter, invitee, invite.expiresAt());
            showGlobalToast("房间邀请", "玩家「" + inviter + "」邀请你加入房间「" + room + "」。");
        }

        @Override
        public void onRoomInviteResult(Payloads.RoomInviteResult result) {
            if (result == null || result.requestId() == null) {
                return;
            }
            String id = result.requestId().toString();
            if (result.success()) {
                MessageCenter.decideByRequest(id, result.accepted()
                        ? MessageCenter.Decision.ACCEPTED : MessageCenter.Decision.DECLINED);
            } else {
                Toast.show(result.message() == null || result.message().isBlank()
                        ? "邀请处理失败" : result.message());
            }
        }

        @Override
        public void onRoomJoinRequest(Payloads.RoomJoinRequest request) {
            if (request == null) {
                return;
            }
            String requester = request.requesterName() == null ? "" : request.requesterName();
            String room = request.roomName() == null ? "" : request.roomName();
            String id = request.requestId() == null ? null : request.requestId().toString();
            String roomId = request.roomId() == null ? null : request.roomId().toString();
            MessageCenter.addRoomJoinRequest(id, roomId, room, requester);
            showGlobalToast("加入房间申请", "玩家「" + requester + "」申请加入房间「" + room
                    + "」，请审批。");
        }

        @Override
        public void onRoomJoinResult(Payloads.RoomJoinResult result) {
            if (result == null || result.requestId() == null) {
                return;
            }
            String id = result.requestId().toString();
            if (result.success()) {
                MessageCenter.decideByRequest(id, result.accepted()
                        ? MessageCenter.Decision.ACCEPTED : MessageCenter.Decision.DECLINED);
            } else {
                MessageCenter.invalidateByRequest(id);
                Toast.show(result.message() == null || result.message().isBlank()
                        ? "加入申请处理失败" : result.message());
            }
        }

        @Override
        public void onRoomSongApproval(Payloads.RoomSongApproval approval) {
            if (approval == null) {
                return;
            }
            String requester = approval.requesterName() == null ? "" : approval.requesterName();
            String room = approval.roomName() == null ? "" : approval.roomName();
            Payloads.RoomSongEntry entry = approval.song();
            com.nana.musicplayer.music.SongInfo song = entry == null ? null
                    : new com.nana.musicplayer.music.SongInfo(entry.mid(), entry.title(),
                    entry.artist(), entry.album(), entry.durationSeconds(), entry.cover(),
                    entry.vipOnly());
            String id = approval.requestId() == null ? null : approval.requestId().toString();
            String roomId = approval.roomId() == null ? null : approval.roomId().toString();
            MessageCenter.addRoomSongApproval(id, roomId, room, requester, song,
                    approval.removal());
            String songName = entry == null ? "未知歌曲" : entry.title();
            if (approval.removal()) {
                showGlobalToast("删除歌曲审批", "玩家「" + requester + "」申请从房间「" + room
                        + "」删除歌曲「" + songName + "」。");
            } else {
                showGlobalToast("添加歌曲审批", "玩家「" + requester + "」申请向房间「" + room
                        + "」添加歌曲「" + songName + "」。");
            }
        }

        @Override
        public void onRoomSongApprovalResult(Payloads.RoomSongApprovalResult result) {
            if (result == null || result.requestId() == null) {
                return;
            }
            String id = result.requestId().toString();
            if (result.success()) {
                MessageCenter.decideByRequest(id, result.accepted()
                        ? MessageCenter.Decision.ACCEPTED : MessageCenter.Decision.DECLINED);
            } else {
                Toast.show(result.message() == null || result.message().isBlank()
                        ? "审批处理失败" : result.message());
            }
        }

        @Override
        public void onRoomRequestInvalidated(java.util.UUID requestId) {
            MessageCenter.invalidateByRequest(requestId == null ? null : requestId.toString());
        }

        @Override
        public void onNotice(String title, String message) {
            if (message != null && !message.isBlank()) {
                MessageCenter.addText(title == null || title.isBlank() ? "通知" : title, message);
                Toast.show(message);
            }
        }

        @Override
        public void onSharePlayers(List<Payloads.ShareTarget> players) {
            PlayerWindow.onSharePlayers(players);
        }

        @Override
        public void onSongShare(Payloads.SongShare share) {
            PlayerWindow.onSongShare(share);
        }

        @Override
        public void onShareResult(Payloads.ShareResult result) {
            PlayerWindow.onShareResult(result);
        }
    };

    private static final List<MemberInfo> CURRENT_MEMBERS = new ArrayList<>();
    /** 本地玩家所属房间的共享歌单（即使未查看房间页也会同步）。 */
    private static final List<com.nana.musicplayer.music.SongInfo> ROOM_SONGS =
            new ArrayList<>();
    /** 房间歌单；未知时为空。 */
    public static java.util.List<com.nana.musicplayer.music.SongInfo> roomSongs() {
        return ROOM_SONGS;
    }

    /** 右侧歌曲列表正在显示房间歌单时为 true。 */
    private static final Signal<Boolean> ROOM_SONGS_VIEW = Signal.of(false);
    /** 服务端下发的各成员权限。 */
    private static final java.util.Map<java.util.UUID, Perms> ROOM_PERMS =
            new java.util.HashMap<>();
    /** 本地玩家的权限；不在房间时无权限（can() 在非房间状态下直接放行）。 */
    private static Perms myPerms = Perms.NONE;

    public static Network.ClientHooks hooks() {
        return HOOKS;
    }

    /** 按 UUID 取玩家皮肤纹理；找不到时调用方回退到默认头像图标。 */
    private static String skinOf(java.util.UUID id) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null && id != null) {
            var info = connection.getPlayerInfo(id);
            if (info != null) {
                return info.getSkin().texture().toString();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ 导航

    /** 把左栏切换到房间大厅。 */
    static void show() {
        SearchPanel.close();
        LOBBY.set(true);
        ROOM_OPEN.set(false);
        PlayerWindow.setMainVisible(false);
        refreshList();
        PacketDistributor.sendToServer(new Payloads.RequestRooms());
    }

    static void hide() {
        LOBBY.set(false);
        ROOM_OPEN.set(false);
    }

    /** 退出服务器/客户端断线：清空所有房间状态并恢复本地播放队列。 */
    public static void onDisconnect() {
        ROOM_SONGS.clear();
        leaveRoomSongsView();
        myRoomId = null;
        myRoomHost = false;
        myPerms = Perms.NONE;
        IN_ROOM.set(false);
        ROOM_APPROVE_SONG_ADDS.set(true);
        RoomBroadcaster.reset();
        syncMemberPlaybackMode();
        reset();
    }

    /** 窗口重建/关闭：从干净状态重新开始。 */
    static void reset() {
        LOBBY.set(false);
        ROOM_OPEN.set(false);
        CREATE_OPEN.set(false);
        DELETE_OPEN.set(false);
        closingCreate = false;
        currentRoom = null;
        myRoomId = null;
        menuMember = null;
        PERM_OPEN.set(false);
        INVITE_OPEN.set(false);
        inviteList = null;
        ONLINE.clear();
        INVITE_SELECTED.clear();
        list = null;
        memberList = null;
    }

    /** 离开房间页但不退出房间（打开主页时使用）。 */
    static void forgetPage() {
        LOBBY.set(false);
        ROOM_OPEN.set(false);
        currentRoom = null;
        leaveRoomSongsView();
    }

    /** 关闭所有临时卡片；页面记忆本身保留。 */
    static void closeTransient() {
        CREATE_OPEN.set(false);
        closingCreate = false;
        renameDialog = false;
        DELETE_OPEN.set(false);
        INVITE_OPEN.set(false);
        PERM_OPEN.set(false);
        ROOM_SETTINGS.set(false);
        LEAVE_OPEN.set(false);
    }

    /** 记住当前页面，窗口重建后据此恢复。 */
    static void savePageMemory() {
        PAGE_MEMORY = currentRoom != null ? currentRoom.id().toString()
                : Boolean.TRUE.equals(LOBBY.peek()) ? "lobby" : null;
        SONGS_VIEW_MEMORY = Boolean.TRUE.equals(ROOM_SONGS_VIEW.peek());
        com.nana.musicplayer.NanaMusicPlayer.LOGGER.info(
                "[room] save page memory {} songsView={}", PAGE_MEMORY, SONGS_VIEW_MEMORY);
    }

    /** 窗口重建后恢复到此前显示的页面（大厅 / 房间 / 房间歌单）。 */
    static void restoreOnAttach() {
        com.nana.musicplayer.NanaMusicPlayer.LOGGER.info(
                "[room] restore: memory={} songsViewMem={} currentRoom={}",
                PAGE_MEMORY, SONGS_VIEW_MEMORY, currentRoom == null ? "none" : currentRoom.id());
        closeTransient();
        ROOM_SONGS_VIEW.set(SONGS_VIEW_MEMORY);
        if (currentRoom == null && PAGE_MEMORY != null && !"lobby".equals(PAGE_MEMORY)) {
            java.util.UUID remembered = java.util.UUID.fromString(PAGE_MEMORY);
            for (RoomEntry entry : ROOMS) {
                if (entry.id().equals(remembered)) {
                    currentRoom = entry;
                    break;
                }
            }
            if (currentRoom != null) {
                ROOM_SONGS_VIEW.set(SONGS_VIEW_MEMORY);
            } else if (remembered != null) {
                // 大厅列表尚未加载：先保留记住的房间作为占位，
                // 等服务端补充详情。
                currentRoom = new RoomEntry(remembered, "", null, 0);
                ROOM_SONGS_VIEW.set(SONGS_VIEW_MEMORY);
            }
        } else if (currentRoom == null && "lobby".equals(PAGE_MEMORY)) {
            LOBBY.set(true);
        }
        // 重建后的窗口拥有全新的元素：丢弃旧虚拟列表，否则 ensureList()/ensureMemberList()
        // 会继续返回过期实例，导致无法渲染。
        list = null;
        memberList = null;
        inviteList = null;
        if (currentRoom != null) {
            LOBBY.set(false);
            ROOM_OPEN.set(true);
            PlayerWindow.setMainVisible(false);
            PlayerWindow.setText("room-title", currentRoom.name());
            PacketDistributor.sendToServer(new Payloads.RequestRoomInfo(currentRoom.id()));
            ensureMemberList();
            if (memberList != null) {
                memberList.emptyText("");
                memberList.items(List.of());
                memberList.refresh();
            }
            if (Boolean.TRUE.equals(ROOM_SONGS_VIEW.peek())) {
                PlayerWindow.showRoomSongs(ROOM_SONGS);
                // 同时从当前播放队列中移除已删除的曲目。
                com.nana.musicplayer.music.MusicLibrary.get().controller()
                        .syncQueue("__room__", "房间歌曲", ROOM_SONGS);
            }
            return;
        }
        if (Boolean.TRUE.equals(LOBBY.peek())) {
            LOBBY.set(true);
            ROOM_OPEN.set(false);
            PlayerWindow.setMainVisible(false);
            refreshList();
            PacketDistributor.sendToServer(new Payloads.RequestRooms());
            if (Boolean.TRUE.equals(ROOM_SONGS_VIEW.peek())) {
                PlayerWindow.showRoomSongs(ROOM_SONGS);
                // 同时从当前播放队列中移除已删除的曲目。
                com.nana.musicplayer.music.MusicLibrary.get().controller()
                        .syncQueue("__room__", "房间歌曲", ROOM_SONGS);
            }
            return;
        }
        PlayerWindow.showMainPageOnly();
    }

    /** 打开已创建的某个房间：用成员列表替换大厅。 */
    static void enterRoom(RoomEntry room) {
        if (room == null) {
            return;
        }
        com.nana.musicplayer.NanaMusicPlayer.LOGGER.info("[room] enter view {} ({})",
                room.name(), room.id());
        currentRoom = room;
        LOBBY.set(false);
        ROOM_OPEN.set(true);
        PacketDistributor.sendToServer(new Payloads.RequestRoomInfo(room.id()));
        // 等服务端响应后才显示按钮，否则会闪出上一个房间的状态。
        CAN_JOIN.set(false);
        IN_ROOM.set(false);
        PlayerWindow.setText("room-title", room.name());
        refreshHostOnlyRoomControls();
        // 等服务端响应前先显示空列表，且不显示“没有玩家”文案。
        ensureMemberList();
        if (memberList != null) {
            memberList.emptyText("");
            memberList.items(List.of());
            memberList.refresh();
        }
    }

    /** 申请加入当前查看的房间；需要房主审批。 */
    static void joinRoom() {
        if (currentRoom == null) {
            return;
        }
        // 申请提交后保持预览页和按钮不变：服务端提示已提交，拒绝后可直接再次申请；
        // 房主同意时服务端下发 RoomInfo，客户端再切换到房间内。
        PacketDistributor.sendToServer(new Payloads.JoinRoom(currentRoom.id()));
    }

    static void backToLobby() {
        // 返回只关闭房间视图：玩家仍是房间成员，直到显式退出房间或断线。
        com.nana.musicplayer.NanaMusicPlayer.LOGGER.info("[room] back to lobby: inRoom={} host={}",
                IN_ROOM.peek(), isHost());
        ROOM_OPEN.set(false);
        LOBBY.set(true);
        currentRoom = null;
        CURRENT_MEMBERS.clear();
        CAN_JOIN.set(false);
        IN_ROOM.set(false);
        PacketDistributor.sendToServer(new Payloads.RequestRooms());
        refreshList();
    }

    /** 主动退出房间：放弃成员身份（断线或被移出时服务端也会移除成员资格）。 */
    static void leaveRoom() {
        leaveRoomSongsView();
        myRoomId = null;
        myRoomHost = false;
        myPerms = Perms.NONE;
        ROOM_APPROVE_SONG_ADDS.set(true);
        ROOM_SONGS.clear();
        RoomBroadcaster.reset();
        syncMemberPlaybackMode();
        PacketDistributor.sendToServer(new Payloads.LeaveRoom());
        ROOM_OPEN.set(false);
        LOBBY.set(true);
        currentRoom = null;
        CURRENT_MEMBERS.clear();
        CAN_JOIN.set(false);
        IN_ROOM.set(false);
        PacketDistributor.sendToServer(new Payloads.RequestRooms());
        refreshList();
    }

    // ------------------------------------------------------------------ 状态

    /**
     * 只上报「已安装模组」的存在性（状态 0）。在客户端加入服务器时立即发送，
     * 这样即使玩家没有打开播放器界面，也会出现在歌曲分享的玩家列表中。
     */
    public static void reportPresence() {
        if (Minecraft.getInstance().player == null) {
            return;
        }
        PacketDistributor.sendToServer(new Payloads.ReportStatus(Payloads.MemberEntry.STATUS_NONE));
    }

    /** 上报本机的登录/VIP 状态：其他客户端据此显示成员名字颜色，服务端据此校验 VIP 播放与模组在线状态。 */
    static void reportStatus() {
        int status;
        if (!PlayerWindow.loggedInNow()) {
            status = Payloads.MemberEntry.STATUS_LOGGED_OUT;
        } else {
            int kind = PlayerWindow.vipKindNow();
            status = kind >= 3 ? Payloads.MemberEntry.STATUS_SVIP
                    : kind == 2 ? Payloads.MemberEntry.STATUS_VIP
                    : Payloads.MemberEntry.STATUS_NONE;
        }
        PacketDistributor.sendToServer(new Payloads.ReportStatus(status));
    }

    // ------------------------------------------------------------------ 房间歌单

    static Signal<Boolean> roomSongsView() {
        return ROOM_SONGS_VIEW;
    }

    /** 向共享房间歌单添加歌曲。 */
    static void addSongToRoom(com.nana.musicplayer.music.SongInfo song) {
        addSongToRoom(song, "");
    }

    /**
     * @param afterMid 非空时请求服务端把歌曲插到该歌曲后面；空串表示追加到房间列表末尾。
     *                 权限和审批始终由服务端按房间状态判断。
     */
    static void addSongToRoom(com.nana.musicplayer.music.SongInfo song, String afterMid) {
        if (song == null || myRoomId == null) {
            return;
        }
        PacketDistributor.sendToServer(new Payloads.AddRoomSong(myRoomId,
                new Payloads.RoomSongEntry(song.mid(), song.title(), song.artist(), song.album(),
                        song.coverUrl(), song.durationSeconds(), song.vipOnly()),
                afterMid == null ? "" : afterMid));
    }

    /** 请求删除房间歌曲：权限和审批开关都由服务端最终判定。 */
    static void removeSongFromRoom(com.nana.musicplayer.music.SongInfo song) {
        if (song == null || myRoomId == null) {
            return;
        }
        if (!canAddSongs()) {
            Toast.show("你没有删除歌曲的权限哦");
            return;
        }
        boolean approval = roomAddNeedsApproval();
        PacketDistributor.sendToServer(new Payloads.RemoveRoomSong(myRoomId, song.mid()));
        if (approval) {
            Toast.show("已提交房主审批啦");
        }
    }

    /** 在普通歌单和房间歌单之间切换右侧歌曲列表。 */
    static void toggleRoomSongs() {
        if (PlayerWindow.isRoomSongsShown()) {
            leaveRoomSongsView();
            return;
        }
        ROOM_SONGS_VIEW.set(true);
        PlayerWindow.showRoomSongs(ROOM_SONGS);
    }

    /** 离开房间歌单视图，恢复之前的歌单。 */
    static void leaveRoomSongsView() {
        ROOM_SONGS_VIEW.set(false);
        PlayerWindow.exitRoomSongs();
    }

    /** 右侧列表当前是否属于房间。 */
    public static boolean isShowingRoomSongs() {
        return Boolean.TRUE.equals(ROOM_SONGS_VIEW.peek()) && PlayerWindow.isRoomSongsShown();
    }

    // ------------------------------------------------------------------ 权限

    /** 本地玩家是当前查看房间的成员时为 true。 */
    public static boolean inRoomNow() {
        return Boolean.TRUE.equals(IN_ROOM.peek());
    }

    /** 本地玩家属于任意房间时为 true，即使正在查看其他页面。 */
    public static boolean isMember() {
        return myRoomId != null;
    }

    /** 本地玩家所属的房间；不属于任何房间时为 null。 */
    public static java.util.UUID myRoomId() {
        return myRoomId;
    }

    public static java.util.UUID currentRoomId() {
        return currentRoom == null ? null : currentRoom.id();
    }

    /** 本地玩家是自己所属房间的房主时为 true，即使未查看该房间页。 */
    public static boolean isMyRoomHost() {
        return myRoomId != null && myRoomHost;
    }

    /** 根据成员/房主身份切换本地播放队列与房间歌曲队列。 */
    private static void syncMemberPlaybackMode() {
        var controller = com.nana.musicplayer.music.MusicLibrary.get().controller();
        boolean listener = myRoomId != null && !myRoomHost;
        if (listener == controller.isRoomListener()) {
            return;
        }
        if (listener) {
            controller.enterRoomListener(ROOM_SONGS);
        } else if (myRoomId != null) {
            // 队员升为房主：直接保留当前队列和播放，不恢复进房前的本地队列。
            controller.promoteToRoomHost();
        } else {
            // 真正离开房间：恢复进房前保存的本地队列。
            controller.leaveRoomListener();
        }
        PlayerWindow.onRoomPlaybackContextChanged();
    }

    /** 当前房间内是否有权手动添加/删除房间歌曲。 */
    public static boolean canAddSongs() {
        if (myRoomId == null) {
            return true;
        }
        return myRoomHost || (myPerms != null && myPerms.addSongs());
    }

    /** 成员手动加歌/删歌是否会被房主审批阻断；房主和无权限者不使用此判断。 */
    public static boolean roomAddNeedsApproval() {
        return isMember() && !isMyRoomHost() && Boolean.TRUE.equals(ROOM_APPROVE_SONG_ADDS.peek());
    }

    /** 房主在房间设置卡切换“成员加歌/删歌是否需要审批”。 */
    static void onRoomApproveSongAddsChanged() {
        if (currentRoom == null || !isMyRoomHost()) {
            return;
        }
        PacketDistributor.sendToServer(new Payloads.SetRoomApproval(currentRoom.id(),
                Boolean.TRUE.equals(ROOM_APPROVE_SONG_ADDS.peek())));
    }

    /** 房间请求消息卡上的同意/拒接按钮：按请求类型发给服务端处理。 */
    static void respondToRoomRequest(String requestId, String requestType, boolean accept) {
        if (requestId == null || requestId.isBlank()) {
            return;
        }
        UUID id;
        try {
            id = UUID.fromString(requestId);
        } catch (IllegalArgumentException ignored) {
            return;
        }
        if (MessageCenter.REQUEST_INVITE.equals(requestType)) {
            PacketDistributor.sendToServer(new Payloads.RoomInviteResponse(id, accept));
        } else if (MessageCenter.REQUEST_SONG_ADD.equals(requestType)
                || MessageCenter.REQUEST_SONG_REMOVE.equals(requestType)) {
            PacketDistributor.sendToServer(new Payloads.RoomSongApprovalResponse(id, accept));
        } else if (MessageCenter.REQUEST_JOIN.equals(requestType)) {
            PacketDistributor.sendToServer(new Payloads.RoomJoinApprovalResponse(id, accept));
        }
    }

    private static void showGlobalToast(String title, String body) {
        io.github.ssbaxys.lumina.hud.Hud.get().toasts().show(
                io.github.ssbaxys.lumina.hud.Toast.info(title, body));
    }

    /** 播放操作的权限检查；不在房间时全部允许。 */
    public static boolean can(Payloads.PlaybackAction action) {
        if (!isMember()) {
            return true;
        }
        Perms perms = myPerms == null ? Perms.NONE : myPerms;
        return switch (action) {
            // 播放/暂停控制由 playPause 管理；上一首/下一首本身会启动一个新曲目，
            // 所以 PLAY 动作也允许拥有 prevNext 的成员发送，否则 next/previous 无法同步。
            case PLAY -> perms.playPause() || perms.prevNext();
            case STOP, PAUSE, RESUME -> perms.playPause();
            case NEXT, PREV -> perms.prevNext();
            case SEEK -> perms.seek();
        };
    }

    // ------------------------------------------------------------------ 邀请玩家

    static void openInvite() {
        if (!isMember()) {
            Toast.show("先加入房间才能邀请玩家哦");
            return;
        }
        if (!isMyRoomHost()) {
            Toast.show("只有房主可以邀请玩家");
            return;
        }
        INVITE_SELECTED.clear();
        INVITE_QUERY.set("");
        lastInviteQuery = "";
        ONLINE.clear();
        ensureInviteList();
        if (inviteList != null) {
            inviteList.items(List.of());
            inviteList.emptyText("正在加载玩家…");
            inviteList.refresh();
        }
        PacketDistributor.sendToServer(new Payloads.RequestPlayers());
        INVITE_OPEN.set(true);
        placeInviteCard();
        animateOpen("invite-card");
    }

    static void closeInvite() {
        animateClose("invite-card", () -> INVITE_OPEN.set(false));
    }

    /** 向选中的在线玩家发送房间邀请；对方接受后才会加入。 */
    static void confirmInvite() {
        if (!isMyRoomHost()) {
            closeInvite();
            Toast.show("只有房主可以邀请玩家");
            return;
        }
        if (myRoomId == null || INVITE_SELECTED.isEmpty()) {
            closeInvite();
            return;
        }
        List<java.util.UUID> targets = new ArrayList<>(INVITE_SELECTED);
        PacketDistributor.sendToServer(new Payloads.InviteMembers(myRoomId, targets));
        INVITE_SELECTED.clear();
        closeInvite();
        Toast.show("已发送房间邀请");
    }

    /** 读取当前服务器玩家列表（排除自己）。 */
    private static void reloadOnlinePlayers() {
        ONLINE.clear();
        Minecraft minecraft = Minecraft.getInstance();
        var connection = minecraft.getConnection();
        if (connection == null || minecraft.player == null) {
            return;
        }
        String self = minecraft.player.getGameProfile().getName();
        for (var info : connection.getOnlinePlayers()) {
            String name = info.getProfile().getName();
            if (name.equals(self)) {
                continue;
            }
            ONLINE.add(new OnlinePlayer(name, info.getProfile().getId(),
                    info.getSkin().texture().toString(), 0));
        }
        ONLINE.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        applyInviteFilter();
    }

    /** 只保留名字包含搜索文本的玩家。 */
    private static void applyInviteFilter() {
        String query = INVITE_QUERY.peek();
        String needle = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
        List<OnlinePlayer> filtered = new ArrayList<>();
        for (OnlinePlayer player : ONLINE) {
            if (needle.isEmpty() || player.name().toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                filtered.add(player);
            }
        }
        if (inviteList != null) {
            inviteList.items(filtered);
            inviteList.emptyText(ONLINE.isEmpty() ? "没有在线玩家" : "没有匹配的玩家");
            inviteList.refresh();
        }
    }

    private static void ensureInviteList() {
        if (inviteList != null) {
            return;
        }
        UiElement host = PlayerWindow.find("invite-list-host");
        if (host == null) {
            return;
        }
        inviteList = new VirtualList<>(10f, MusicRoomPanel::paintOnlineRow);
        inviteList.width(Dim.FILL);
        inviteList.height(Dim.FILL);
        inviteList.grow(1f);
        inviteList.zebra(false);
        inviteList.rowChrome(false);
        inviteList.emptyText("没有在线玩家");
        inviteList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f));
        inviteList.items(List.of());
        inviteList.onActivate(MusicRoomPanel::toggleInviteSelection);
        inviteList.activateOnClick(true);
        host.addChild(inviteList);
    }

    private static void toggleInviteSelection(OnlinePlayer player) {
        if (player == null) {
            return;
        }
        if (!INVITE_SELECTED.remove(player.id())) {
            INVITE_SELECTED.add(player.id());
        }
        if (inviteList != null) {
            inviteList.refresh();
        }
    }

    private static void paintOnlineRow(Canvas canvas, OnlinePlayer player, int index,
                                       float x, float y, float w, float h,
                                       VirtualList.RowState row) {
        if (INVITE_SELECTED.contains(player.id())) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(5f), Brush.solid(0x22000000));
        } else if (row.hovered()) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(5f), Brush.solid(ROW_HOVER));
        }
        float avatar = h - 1f;
        float avatarX = x + 2f;
        float avatarY = y + 0.5f;
        drawAvatar(canvas, player.skinTexture(), avatarX, avatarY, avatar);
        TextMetrics metrics = canvas.textMetrics();
        float textX = avatarX + avatar + 3f;
        float line = metrics.lineHeight() * 0.62f;
        canvas.save();
        canvas.translate(textX, y + (h - line) / 2f);
        canvas.scale(0.62f, 0.62f);
        String inviteName = fit(metrics, player.name(), (x + w - 6f - textX) / 0.62f);
        canvas.drawText(inviteName, 0f, 0f, playerNameColor(player.status()), false);
        canvas.restore();
    }

    /** 邀请卡片显示前先居中。 */
    private static void placeInviteCard() {
        UiElement card = PlayerWindow.find("invite-card");
        if (card == null || card.parent() == null) {
            return;
        }
        UiElement parent = card.parent();
        if (parent.width() <= 0f || parent.height() <= 0f) {
            return;
        }
        card.measure(parent.width(), parent.height());
        float width = card.measuredWidth() > 0f ? card.measuredWidth() : parent.width() * 0.4f;
        float height = card.measuredHeight() > 0f ? card.measuredHeight() : 260f;
        var params = card.layoutParams();
        params.absolute = true;
        params.right = Float.NaN;
        params.bottom = Float.NaN;
        params.left = (parent.width() - width) / 2f;
        params.top = (parent.height() - height) / 2f;
        card.invalidateLayout();
    }

    /** ESC：关闭最上层的房间卡片，有卡片被关闭时返回 true。 */
    static boolean closeTopmostCard() {
        if (Boolean.TRUE.equals(LEAVE_OPEN.peek())) {
            cancelLeave();
            return true;
        }
        if (Boolean.TRUE.equals(DELETE_OPEN.peek())) {
            cancelDelete();
            return true;
        }
        if (Boolean.TRUE.equals(ROOM_SETTINGS.peek())) {
            closeRoomSettings();
            return true;
        }
        if (Boolean.TRUE.equals(PERM_OPEN.peek())) {
            cancelPermission();
            return true;
        }
        if (Boolean.TRUE.equals(INVITE_OPEN.peek())) {
            closeInvite();
            return true;
        }
        if (Boolean.TRUE.equals(CREATE_OPEN.peek())) {
            closeCreateCard();
            return true;
        }
        return false;
    }

    /** 是否有任一房间卡片（退出/删除/设置/权限/邀请/创建）处于打开状态。 */
    static boolean hasCardOpen() {
        return Boolean.TRUE.equals(LEAVE_OPEN.peek())
                || Boolean.TRUE.equals(DELETE_OPEN.peek())
                || Boolean.TRUE.equals(ROOM_SETTINGS.peek())
                || Boolean.TRUE.equals(PERM_OPEN.peek())
                || Boolean.TRUE.equals(INVITE_OPEN.peek())
                || Boolean.TRUE.equals(CREATE_OPEN.peek());
    }

    // ------------------------------------------------------------------ 房主辅助方法

    private static String localPlayerName() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.player == null ? "" : minecraft.player.getGameProfile().getName();
    }

    private static java.util.UUID localPlayerId() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.player == null ? null : minecraft.player.getUUID();
    }

    /** 本地玩家是当前打开房间的房主时为 true。 */
    public static boolean isHostNow() {
        return isHost();
    }

    /** 本地玩家是自己所属房间的房主时为 true，即使未查看该房间页。 */
    public static boolean isMyRoomHostNow() {
        return isMyRoomHost();
    }

    private static boolean isHost() {
        return currentRoom != null && currentRoom.isHost(localPlayerId());
    }

    /** 房间标题旁的改名按钮、房间设置齿轮和邀请玩家图标只对房主显示。 */
    private static void refreshHostOnlyRoomControls() {
        boolean host = isHost();
        UiElement remove = PlayerWindow.find("room-remove");
        if (remove != null) {
            remove.setVisible(host);
        }
        UiElement rename = PlayerWindow.find("room-name-edit");
        if (rename != null) {
            rename.setVisible(host);
        }
        UiElement invite = PlayerWindow.find("room-action-invite");
        if (invite != null) {
            invite.setVisible(host);
        }
    }

    // ------------------------------------------------------------------ 成员操作

    /** 为右键菜单对应的成员打开权限卡片。 */
    private static void editPermissions() {
        var root = PlayerWindow.uiRoot();
        if (root != null) {
            root.closePopups();
        }
        Perms current = menuMember == null ? Perms.NONE
                : ROOM_PERMS.getOrDefault(menuMember.id(), Perms.NONE);
        if (currentRoom != null) {
            PacketDistributor.sendToServer(new Payloads.RequestRoomInfo(currentRoom.id()));
        }
        // 仅作草稿：复选框写入这些信号，确认后才发给服务端。
        PERM_ADD_SONGS.set(current.addSongs());
        PERM_PLAY_PAUSE.set(current.playPause());
        PERM_PREV_NEXT.set(current.prevNext());
        PERM_SEEK.set(current.seek());
        // 先定位再显示，避免第一帧跳动。
        placePermCard();
        PERM_OPEN.set(true);
        animateOpen("perm-card");
    }

    private static void setHost() {
        if (menuMember == null) {
            return;
        }
        var root = PlayerWindow.uiRoot();
        if (root != null) {
            root.closePopups();
        }
        if (currentRoom != null) {
            PacketDistributor.sendToServer(new Payloads.TransferHost(currentRoom.id(), menuMember.id()));
        }
    }

    private static void kickMember() {
        if (menuMember == null) {
            return;
        }
        var root = PlayerWindow.uiRoot();
        if (root != null) {
            root.closePopups();
        }
        if (currentRoom != null) {
            PacketDistributor.sendToServer(new Payloads.KickMember(currentRoom.id(), menuMember.id()));
        }
    }

    static void cancelPermission() {
        // 丢弃草稿：恢复该成员当前已保存的权限。
        Perms saved = menuMember == null ? Perms.NONE
                : ROOM_PERMS.getOrDefault(menuMember.id(), Perms.NONE);
        PERM_ADD_SONGS.set(saved.addSongs());
        PERM_PLAY_PAUSE.set(saved.playPause());
        PERM_PREV_NEXT.set(saved.prevNext());
        PERM_SEEK.set(saved.seek());
        PERM_OPEN.set(false);
    }

    static void confirmPermission() {
        if (menuMember != null && currentRoom != null) {
            PacketDistributor.sendToServer(new Payloads.SetPerms(currentRoom.id(), menuMember.id(),
                    Boolean.TRUE.equals(PERM_ADD_SONGS.peek()),
                    Boolean.TRUE.equals(PERM_PLAY_PAUSE.peek()),
                    Boolean.TRUE.equals(PERM_PREV_NEXT.peek()),
                    Boolean.TRUE.equals(PERM_SEEK.peek())));
        }
        PERM_OPEN.set(false);
    }

    /** 权限卡片显示前先居中。 */
    private static void placePermCard() {
        UiElement card = PlayerWindow.find("perm-card");
        if (card == null || card.parent() == null) {
            return;
        }
        UiElement parent = card.parent();
        if (parent.width() <= 0f || parent.height() <= 0f) {
            return;
        }
        card.measure(parent.width(), parent.height());
        float width = card.measuredWidth() > 0f ? card.measuredWidth() : parent.width() * 0.4f;
        float height = card.measuredHeight() > 0f ? card.measuredHeight() : 100f;
        var params = card.layoutParams();
        params.absolute = true;
        params.right = Float.NaN;
        params.bottom = Float.NaN;
        params.left = (parent.width() - width) / 2f;
        params.top = (parent.height() - height) / 2f;
        card.invalidateLayout();
    }

    // ------------------------------------------------------------------ 成员菜单

    /** 右键点击成员行：在鼠标位置弹出菜单（由 lumina 定位，不会在首帧跳动）。 */
    private static void openMemberMenu(MemberInfo member) {
        if (member == null) {
            return;
        }
        if (!isHost()) {
            return;   // 只有房主可以管理成员
        }
        if (member.id().equals(localPlayerId())) {
            return;   // 房主自己的行没有什么可管理的
        }
        var root = PlayerWindow.uiRoot();
        if (root == null) {
            return;
        }
        com.nana.musicplayer.NanaMusicPlayer.LOGGER.info(
                "[room] member menu: {} at {},{}", member.name(), root.mouseX(), root.mouseY());
        boolean self = member.id().equals(localPlayerId());
        String extraRows = self ? "" : """
                  <row class="member-menu-row" on-click="set-host"><label class="member-menu-label">设为房主</label></row>
                  <row class="member-menu-row" on-click="kick-member"><label class="member-menu-label">踢出</label></row>""";
        String html = """
                <style>
                  .member-menu { width: 55px; padding: 4px; gap: 2px; background: #ffffff;
                                 border-radius: 5px; border-width: 0px;
                                 box-shadow: 0 0px 5px rgba(0, 0, 0, 0.14); }
                  .member-menu-title { color: #8a8f98; font-size: 0.72; padding: 1px 4px; }
                  .member-menu-row { width: 100%; height: 12px; padding: 0px 4px;
                                     border-radius: 3px; align-items: center; }
                  .member-menu-row:hover { background: rgba(0, 0, 0, 0.06); }
                  .member-menu-label { color: #2a2321; font-size: 0.82; }
                </style>
                <column class="member-menu">
                  <label class="member-menu-title">{{name}}</label>
                  <row class="member-menu-row" on-click="edit-perms"><label class="member-menu-label">修改权限</label></row>
                  {{rows}}
                </column>
                """.replace("{{name}}", escapeHtml(member.name()))
                .replace("{{rows}}", extraRows);
        menuMember = member;
        try {
            var bindings = new Bindings()
                    .handler("edit-perms", MusicRoomPanel::editPermissions)
                    .handler("set-host", MusicRoomPanel::setHost)
                    .handler("kick-member", MusicRoomPanel::kickMember);
            var built = Markup.build(html, bindings);
            root.showPopup(built.root(), mouseScreenX(root) + 6f, mouseScreenY(root) + 6f);
        } catch (RuntimeException error) {
            com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn("[room] member menu failed", error);
        }
    }

    private static float mouseScreenX(io.github.ssbaxys.lumina.node.UiRoot root) {
        return root.mouseX();
    }

    private static float mouseScreenY(io.github.ssbaxys.lumina.node.UiRoot root) {
        return root.mouseY();
    }

    /** 做最小限度的转义，避免玩家名破坏标记结构。 */
    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ------------------------------------------------------------------ 创建房间

    static void createRoom() {
        if (isMember()) {
            Toast.show("已经在房间里了");
            return;
        }
        NAME.set("");
        showNameDialog(false);
    }

    /** 房主点击房间标题旁的编辑按钮，复用创建房间名字的弹窗。 */
    static void openRenameRoom() {
        if (currentRoom == null || !isMyRoomHost()) {
            return;
        }
        NAME.set(currentRoom.name());
        showNameDialog(true);
    }

    private static void showNameDialog(boolean rename) {
        renameDialog = rename;
        closingCreate = false;
        placeCreateCard();
        CREATE_OPEN.set(true);
        UiElement card = PlayerWindow.find("rooms-create-card");
        if (card != null) {
            card.stopAnimations();
            card.animate(Styles.OPACITY).from(0f).to(1f).duration(0.16f).ease(Easing.OUT_CUBIC).play();
            card.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.16f).ease(Easing.OUT_BACK).play();
        }
    }

    static void cancelCreate() {
        renameDialog = false;
        closeCreateCard();
    }

    static void confirmCreate() {
        String name = NAME.peek() == null ? "" : NAME.peek().trim();
        if (name.isEmpty()) {
            Toast.show("请输入房间名字");
            return;
        }
        String limited = TextWidthLimit.limit(name, 10f);
        if (!limited.equals(name)) {
            name = limited;
            NAME.set(name);
        }
        if (renameDialog) {
            if (currentRoom == null || !isMyRoomHost()) {
                renameDialog = false;
                closeCreateCard();
                return;
            }
            if (name.equals(currentRoom.name())) {
                Toast.show("房间名称未变化");
                return;
            }
            for (RoomEntry room : ROOMS) {
                if (!room.id().equals(currentRoom.id()) && room.name().equals(name)) {
                    Toast.show("已经有同名房间了");
                    return;
                }
            }
            PacketDistributor.sendToServer(new Payloads.RenameRoom(currentRoom.id(), name));
            renameDialog = false;
            closeCreateCard();
            Toast.show("房间名称已修改");
            return;
        }
        for (RoomEntry room : ROOMS) {
            if (room.name().equals(name)) {
                Toast.show("已经有同名房间了");
                return;
            }
        }
        PacketDistributor.sendToServer(new Payloads.CreateRoom(name));
        closeCreateCard();
        Toast.show("房间「" + name + "」已创建");
    }

    private static void closeCreateCard() {
        if (!CREATE_OPEN.peek() || closingCreate) {
            return;
        }
        closingCreate = true;
        UiElement card = PlayerWindow.find("rooms-create-card");
        if (card == null) {
            CREATE_OPEN.set(false);
            closingCreate = false;
            renameDialog = false;
            return;
        }
        card.stopAnimations();
        card.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        card.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    CREATE_OPEN.set(false);
                    closingCreate = false;
                    renameDialog = false;
                    card.stopAnimations();
                    card.clearAnimatedStyle(Styles.OPACITY);
                    card.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    // ------------------------------------------------------------------ 删除房间

    static void askDelete() {
        DELETE_OPEN.set(true);
        animateOpen("room-delete-confirm");
    }

    static void cancelDelete() {
        animateClose("room-delete-confirm", () -> DELETE_OPEN.set(false));
    }

    static void confirmDelete() {
        RoomEntry room = currentRoom;
        animateClose("room-delete-confirm", () -> DELETE_OPEN.set(false));
        if (room == null) {
            return;
        }
        // 删除即离开：不退出房间歌曲视图 / 不清理 myRoomId 的话，客户端会一直以为“还在房间里”，
        // 表现为房间假删除、并且创建房间时提示已在房间。
        leaveRoomSongsView();
        myRoomId = null;
        myRoomHost = false;
        myPerms = Perms.NONE;
        ROOM_APPROVE_SONG_ADDS.set(true);
        ROOM_SONGS.clear();
        RoomBroadcaster.reset();
        syncMemberPlaybackMode();
        PacketDistributor.sendToServer(new Payloads.DeleteRoom(room.id()));
        currentRoom = null;
        ROOM_OPEN.set(false);
        LOBBY.set(true);
        CURRENT_MEMBERS.clear();
        closeRoomSettings();
        refreshList();
    }

    // ------------------------------------------------------------------ 每帧

    /** 状态上报计数器。 */
    private static int statusTick;

    /** 每帧：同步创建按钮可用性、定期上报登录/VIP 状态，并让已打开的创建/邀请卡片保持居中。 */
    static void tick() {
        UiElement createButton = PlayerWindow.find("rooms-create");
        if (createButton != null && createButton.isEnabled() == isMember()) {
            createButton.setEnabled(!isMember());   // 每名玩家只能有一个房间
        }
        if (++statusTick >= 200) {
            statusTick = 0;
            reportStatus();
        }
        if (CREATE_OPEN.peek()) {
            placeCreateCard();
        }
        if (INVITE_OPEN.peek()) {
            placeInviteCard();
            String query = INVITE_QUERY.peek();
            if (query != null && !query.equals(lastInviteQuery)) {
                lastInviteQuery = query;
                applyInviteFilter();
            }
        }
    }

    /** 创建卡片居中；在卡片显示前也会调用。 */
    private static void placeCreateCard() {
        UiElement card = PlayerWindow.find("rooms-create-card");
        if (card == null || card.parent() == null) {
            return;
        }
        UiElement parent = card.parent();
        if (parent.width() <= 0f || parent.height() <= 0f) {
            return;
        }
        card.measure(parent.width(), parent.height());
        float width = card.measuredWidth() > 0f ? card.measuredWidth() : parent.width() * 0.34f;
        float height = card.measuredHeight() > 0f ? card.measuredHeight() : 120f;
        var params = card.layoutParams();
        float left = (parent.width() - width) / 2f;
        float top = (parent.height() - height) / 2f;
        if (Math.abs(params.left - left) < 0.5f && Math.abs(params.top - top) < 0.5f) {
            return;
        }
        params.absolute = true;
        params.right = Float.NaN;
        params.bottom = Float.NaN;
        params.left = left;
        params.top = top;
        card.invalidateLayout();
    }

    // ------------------------------------------------------------------ 列表

    private static void refreshList() {
        ensureList();
        if (list != null) {
            list.items(ROOMS);
            list.emptyText("还没有房间，点击右上角 ＋ 创建一个吧");
            list.refresh();
        }
    }

    private static void ensureList() {
        if (list != null) {
            return;
        }
        UiElement host = PlayerWindow.find("rooms-list-host");
        if (host == null) {
            return;
        }
        list = new VirtualList<>(ROW_HEIGHT, MusicRoomPanel::paintRoomRow);
        list.width(Dim.FILL);
        list.height(Dim.FILL);
        list.grow(1f);
        list.zebra(false);
        list.rowChrome(false);
        list.rowClipMargin(ROW_SHADOW_MARGIN);
        list.emptyText("还没有房间，点击右上角 ＋ 创建一个吧");
        list.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f));
        list.items(ROOMS);
        list.onActivate(MusicRoomPanel::enterRoom);
        list.activateOnClick(true);
        host.addChild(list);
    }

    private static void refreshMembers() {
        ensureMemberList();
        MEMBERS.clear();
        MEMBERS.addAll(CURRENT_MEMBERS);
        if (memberList != null) {
            memberList.items(MEMBERS);
            memberList.emptyText("还没有玩家");
            memberList.refresh();
        }
    }

    /** 构造仅包含本地玩家一行的成员信息。 */
    private static List<MemberInfo> localMember() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            return List.of();
        }
        String name = minecraft.player.getGameProfile().getName();
        String skin = minecraft.player.getSkin().texture().toString();
        return List.of(new MemberInfo(name, skin, minecraft.player.getUUID(), 0));
    }

    private static void ensureMemberList() {
        if (memberList != null) {
            return;
        }
        UiElement host = PlayerWindow.find("room-members-host");
        if (host == null) {
            return;
        }
        memberList = new VirtualList<>(ROW_HEIGHT, MusicRoomPanel::paintMemberRow);
        memberList.width(Dim.FILL);
        memberList.height(Dim.FILL);
        memberList.grow(1f);
        memberList.zebra(false);
        memberList.rowChrome(false);
        memberList.emptyText("还没有玩家");
        memberList.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f));
        memberList.items(MEMBERS);
        memberList.onSecondaryActivate(MusicRoomPanel::openMemberMenu);
        host.addChild(memberList);
    }

    private static void paintRoomRow(Canvas canvas, RoomEntry room, int index,
                                     float x, float y, float w, float h,
                                     VirtualList.RowState row) {
        Radii radii = Radii.all(ROW_RADIUS);
        // 同款 GlassStyle 毛玻璃边缘：外阴影 → 背后模糊 → 白底 / 悬停叠色 → 折射高光。
        canvas.drawOuterShadow(x, y, w, h, radii, ROW_SHADOW);
        canvas.drawBackdropBlur(x, y, w, h, radii, ROW_GLASS_BLUR);
        canvas.fillRoundRect(x, y, w, h, radii, Brush.solid(0x0DFFFFFF));
        if (row.hovered()) {
            canvas.fillRoundRect(x, y, w, h, radii, Brush.solid(ROW_HOVER));
        }
        GlassStyle.rim(canvas, x, y, w, h, radii);
        TextMetrics metrics = canvas.textMetrics();
        float line = metrics.lineHeight() * ROW_FONT;
        canvas.save();
        canvas.translate(x + 6f, y + (h - line) / 2f);
        canvas.scale(ROW_FONT, ROW_FONT);
        canvas.drawText(fit(metrics, room.name(), (w - 40f) / ROW_FONT), 0f, 0f, TEXT_COLOR, false);
        canvas.restore();
        // 右对齐显示成员人数。
        String count = room.memberCount() + " 人";
        float countScale = 0.7f;
        float countWidth = metrics.width(count) * countScale;
        canvas.save();
        canvas.translate(x + w - 6f - countWidth,
                y + (h - metrics.lineHeight() * countScale) / 2f);
        canvas.scale(countScale, countScale);
        canvas.drawText(count, 0f, 0f, MUTED_COLOR, false);
        canvas.restore();
    }

    private static void paintMemberRow(Canvas canvas, MemberInfo member, int index,
                                       float x, float y, float w, float h,
                                       VirtualList.RowState row) {
        if (row.hovered()) {
            canvas.fillRoundRect(x, y, w, h, Radii.all(5f), Brush.solid(ROW_HOVER));
        }
        float avatar = 14f;
        float avatarX = x + 6f;
        float avatarY = y + (h - avatar) / 2f;
        drawAvatar(canvas, member.skinTexture(), avatarX, avatarY, avatar);

        TextMetrics metrics = canvas.textMetrics();
        float line = metrics.lineHeight() * MEMBER_FONT;
        float textX = avatarX + avatar + 6f;
        float badgeY = y + (h - metrics.lineHeight() * 0.6f) / 2f;
        boolean isHost = currentRoom != null && currentRoom.isHost(member.id());
        // 头衔组放在名字前面：房主淡黄色、成员不透明灰色；会员不再显示独立标签，
        // 而是用绿色名字表示 VIP / SVIP。
        String title = isHost ? "房主" : "成员";
        int titleText = isHost ? 0xFFFFFFFF : 0xFFFFFFFF;
        int titleBackground = isHost ? 0xFFFFCF41 : 0xFFCECECE;
        float titleWidth = badgeWidth(metrics, title);
        float nameX = textX + titleWidth + 3f;
        String label = fit(metrics, member.name(),
                (x + w - 8f - nameX) / MEMBER_FONT);
        drawBadge(canvas, textX, badgeY, title, titleText, titleBackground);
        canvas.save();
        canvas.translate(nameX, y + (h - line) / 2f);
        canvas.scale(MEMBER_FONT, MEMBER_FONT);
        canvas.drawText(label, 0f, 0f, playerNameColor(member.status()), false);
        canvas.restore();
    }

    /** VIP / SVIP 的名字显示为绿色，其他玩家使用普通文字颜色。 */
    private static int playerNameColor(int status) {
        return status == Payloads.MemberEntry.STATUS_VIP
                || status == Payloads.MemberEntry.STATUS_SVIP
                ? 0xFF3BA55C : TEXT_COLOR;
    }

    /** 从玩家皮肤取头部纹理；缺失或失败时回退到默认头像图标。 */
    private static void drawAvatar(Canvas canvas, String skinTexture, float x, float y, float size) {
        if (skinTexture != null && !skinTexture.isBlank()) {
            try {
                TextureRef skin = TextureRef.of(skinTexture);
                // 脸部是 64x64 皮肤中 (8,8) 处的 8x8 区域，换算为 0..1 的 u/v 坐标。
                canvas.drawTexture(skin, x, y, size, size,
                        8f / 64f, 8f / 64f, 16f / 64f, 16f / 64f, 0xFFFFFFFF);
                return;
            } catch (RuntimeException ignored) {
                // 回退到默认头像图标
            }
        }
        canvas.drawTexture(IconTextures.ref("nanamusicplayer:textures/gui/icons/user.png"),
                x, y, size, size, 0xFFFFFFFF);
    }

    private static float badgeWidth(TextMetrics metrics, String label) {
        return metrics.width(label) * 0.6f + 6f;
    }

    /** 小型圆角文字徽章；返回徽章宽度，以便在其后排列成员名。 */
    private static float drawBadge(Canvas canvas, float x, float y, String label, int color,
                                   int background) {
        TextMetrics metrics = canvas.textMetrics();
        float font = 0.6f;
        float width = badgeWidth(metrics, label);
        float height = metrics.lineHeight() * font + 2f;
        // 调用方传入文字行顶部；1px 顶部内边距属于胶囊本身，
        // 因此把胶囊上移，让徽章文字与名字对齐。
        canvas.fillRoundRect(x, y - 1f, width, height, Radii.all(height / 2f),
                Brush.solid(background));
        canvas.save();
        canvas.translate(x + 3f, y);
        canvas.scale(font, font);
        canvas.drawText(label, 0f, 0f, color, false);
        canvas.restore();
        return width;
    }

    /** 房间卡片的淡入 + 轻微缩放进场动画。 */
    private static void animateOpen(String id) {
        UiElement card = PlayerWindow.find(id);
        if (card == null) {
            return;
        }
        card.stopAnimations();
        card.animate(Styles.OPACITY).from(0f).to(1f).duration(0.16f).ease(Easing.OUT_CUBIC).play();
        card.animate(Styles.SCALE).from(0.94f).to(1f).duration(0.16f).ease(Easing.OUT_BACK).play();
    }

    /** 淡出 + 轻微缩放出场，然后执行 {@code after}。 */
    private static void animateClose(String id, Runnable after) {
        UiElement card = PlayerWindow.find(id);
        if (card == null) {
            after.run();
            return;
        }
        card.stopAnimations();
        card.animate(Styles.SCALE).from(1f).to(0.94f).duration(0.12f).ease(Easing.IN_CUBIC).play();
        card.animate(Styles.OPACITY).from(1f).to(0f).duration(0.12f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    after.run();
                    card.stopAnimations();
                    card.clearAnimatedStyle(Styles.OPACITY);
                    card.clearAnimatedStyle(Styles.SCALE);
                }).play();
    }

    /** 文本宽度超过 {@code maxWidth} 时用省略号截断。 */
    private static String fit(TextMetrics metrics, String text, float maxWidth) {
        if (metrics.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        for (int length = text.length() - 1; length > 0; length--) {
            String candidate = text.substring(0, length) + ellipsis;
            if (metrics.width(candidate) <= maxWidth) {
                return candidate;
            }
        }
        return ellipsis;
    }
}

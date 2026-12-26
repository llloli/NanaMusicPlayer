package com.nana.musicplayer.network;

import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.server.RoomManager;
import com.nana.musicplayer.server.SongShareManager;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.List;

/**
 * 在客户端与服务端注册音乐房间与歌曲分享数据包。
 *
 * <p>服务端处理主要集中在 {@link RoomManager}，歌曲分享由 {@link SongShareManager} 处理；
 * 客户端回调在客户端初始化时通过 {@link ClientHooks} 注入，
 * 因此本类不引用仅客户端存在的 UI 代码。</p>
 */
@EventBusSubscriber(modid = NanaMusicPlayer.MODID, bus = EventBusSubscriber.Bus.MOD)
public final class Network {
    /** 由客户端 UI 层实现。 */
    public interface ClientHooks {
        void onRoomList(List<Payloads.RoomSummary> rooms);

        void onRoomInfo(Payloads.RoomInfo info);

        void onPlayerList(List<Payloads.MemberEntry> players);

        void onNotice(String title, String message);

        void onRoomPlayback(Payloads.RoomPlaybackEvent event);

        void onRoomSongs(Payloads.RoomSongs songs);

        void onRoomInvite(Payloads.RoomInvite invite);

        void onRoomInviteResult(Payloads.RoomInviteResult result);

        void onRoomJoinRequest(Payloads.RoomJoinRequest request);

        void onRoomJoinResult(Payloads.RoomJoinResult result);

        void onRoomSongApproval(Payloads.RoomSongApproval approval);

        void onRoomSongApprovalResult(Payloads.RoomSongApprovalResult result);

        void onRoomRequestInvalidated(java.util.UUID requestId);

        void onSharePlayers(List<Payloads.ShareTarget> players);

        void onSongShare(Payloads.SongShare share);

        void onShareResult(Payloads.ShareResult result);
    }

    private static ClientHooks clientHooks;

    private Network() {
    }

    /** 在客户端初始化时调用；服务端代码从不设置。 */
    public static void setClientHooks(ClientHooks hooks) {
        clientHooks = hooks;
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        // 8: 歌曲审批同时覆盖添加和删除，RoomSongApproval 新增 removal 标记。
        PayloadRegistrar registrar = event.registrar("8");

        registrar.playToServer(Payloads.CreateRoom.TYPE, Payloads.CreateRoom.CODEC,
                RoomManager::onCreate);
        registrar.playToServer(Payloads.JoinRoom.TYPE, Payloads.JoinRoom.CODEC,
                RoomManager::onJoin);
        registrar.playToServer(Payloads.LeaveRoom.TYPE, Payloads.LeaveRoom.CODEC,
                RoomManager::onLeave);
        registrar.playToServer(Payloads.DeleteRoom.TYPE, Payloads.DeleteRoom.CODEC,
                RoomManager::onDelete);
        registrar.playToServer(Payloads.RenameRoom.TYPE, Payloads.RenameRoom.CODEC,
                RoomManager::onRename);
        registrar.playToServer(Payloads.KickMember.TYPE, Payloads.KickMember.CODEC,
                RoomManager::onKick);
        registrar.playToServer(Payloads.TransferHost.TYPE, Payloads.TransferHost.CODEC,
                RoomManager::onTransferHost);
        registrar.playToServer(Payloads.InviteMembers.TYPE, Payloads.InviteMembers.CODEC,
                RoomManager::onInvite);
        registrar.playToServer(Payloads.RoomInviteResponse.TYPE, Payloads.RoomInviteResponse.CODEC,
                RoomManager::onInviteResponse);
        registrar.playToServer(Payloads.RoomJoinApprovalResponse.TYPE,
                Payloads.RoomJoinApprovalResponse.CODEC, RoomManager::onJoinApprovalResponse);
        registrar.playToServer(Payloads.RoomSongApprovalResponse.TYPE,
                Payloads.RoomSongApprovalResponse.CODEC, RoomManager::onSongApprovalResponse);
        registrar.playToServer(Payloads.SetRoomApproval.TYPE, Payloads.SetRoomApproval.CODEC,
                RoomManager::onSetRoomApproval);
        registrar.playToServer(Payloads.ReportStatus.TYPE, Payloads.ReportStatus.CODEC,
                RoomManager::onReportStatus);
        registrar.playToServer(Payloads.AddRoomSong.TYPE, Payloads.AddRoomSong.CODEC,
                RoomManager::onAddRoomSong);
        registrar.playToServer(Payloads.RemoveRoomSong.TYPE, Payloads.RemoveRoomSong.CODEC,
                RoomManager::onRemoveRoomSong);
        registrar.playToServer(Payloads.SetPerms.TYPE, Payloads.SetPerms.CODEC,
                RoomManager::onSetPerms);
        registrar.playToServer(Payloads.RoomPlayback.TYPE, Payloads.RoomPlayback.CODEC,
                RoomManager::onRoomPlayback);
        registrar.playToServer(Payloads.RequestRoomPlayback.TYPE, Payloads.RequestRoomPlayback.CODEC,
                RoomManager::onRequestRoomPlayback);
        registrar.playToServer(Payloads.RequestPlayers.TYPE, Payloads.RequestPlayers.CODEC,
                RoomManager::onRequestPlayers);
        registrar.playToServer(Payloads.RequestSharePlayers.TYPE, Payloads.RequestSharePlayers.CODEC,
                SongShareManager::onRequestPlayers);
        registrar.playToServer(Payloads.ShareSongToPlayer.TYPE, Payloads.ShareSongToPlayer.CODEC,
                SongShareManager::onShareToPlayer);
        registrar.playToServer(Payloads.ShareSongToServer.TYPE, Payloads.ShareSongToServer.CODEC,
                SongShareManager::onShareToServer);
        registrar.playToServer(Payloads.RequestRoomInfo.TYPE, Payloads.RequestRoomInfo.CODEC,
                RoomManager::onRequestRoomInfo);
        registrar.playToServer(Payloads.RequestRooms.TYPE, Payloads.RequestRooms.CODEC,
                RoomManager::onRequestRooms);

        registrar.playToClient(Payloads.RoomList.TYPE, Payloads.RoomList.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomList(payload.rooms());
                    }
                }));
        registrar.playToClient(Payloads.RoomInfo.TYPE, Payloads.RoomInfo.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomInfo(payload);
                    }
                }));
        registrar.playToClient(Payloads.RoomSongs.TYPE, Payloads.RoomSongs.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomSongs(payload);
                    }
                }));
        registrar.playToClient(Payloads.RoomInvite.TYPE, Payloads.RoomInvite.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomInvite(payload);
                    }
                }));
        registrar.playToClient(Payloads.RoomInviteResult.TYPE, Payloads.RoomInviteResult.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomInviteResult(payload);
                    }
                }));
        registrar.playToClient(Payloads.RoomJoinRequest.TYPE, Payloads.RoomJoinRequest.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomJoinRequest(payload);
                    }
                }));
        registrar.playToClient(Payloads.RoomJoinResult.TYPE, Payloads.RoomJoinResult.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomJoinResult(payload);
                    }
                }));
        registrar.playToClient(Payloads.RoomSongApproval.TYPE, Payloads.RoomSongApproval.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomSongApproval(payload);
                    }
                }));
        registrar.playToClient(Payloads.RoomSongApprovalResult.TYPE,
                Payloads.RoomSongApprovalResult.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomSongApprovalResult(payload);
                    }
                }));
        registrar.playToClient(Payloads.RoomPlaybackEvent.TYPE, Payloads.RoomPlaybackEvent.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomPlayback(payload);
                    }
                }));
        registrar.playToClient(Payloads.RoomRequestInvalidated.TYPE,
                Payloads.RoomRequestInvalidated.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onRoomRequestInvalidated(payload.requestId());
                    }
                }));
        registrar.playToClient(Payloads.PlayerList.TYPE, Payloads.PlayerList.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onPlayerList(payload.players());
                    }
                }));
        registrar.playToClient(Payloads.Notice.TYPE, Payloads.Notice.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onNotice(payload.title(), payload.message());
                    }
                }));
        registrar.playToClient(Payloads.SharePlayerList.TYPE, Payloads.SharePlayerList.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onSharePlayers(payload.players());
                    }
                }));
        registrar.playToClient(Payloads.SongShare.TYPE, Payloads.SongShare.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onSongShare(payload);
                    }
                }));
        registrar.playToClient(Payloads.ShareResult.TYPE, Payloads.ShareResult.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (clientHooks != null) {
                        clientHooks.onShareResult(payload);
                    }
                }));
    }
}

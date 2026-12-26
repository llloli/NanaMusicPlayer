package com.nana.musicplayer.server;

import com.nana.musicplayer.network.Payloads;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 歌曲分享的服务器逻辑：目标列表、定向分享与全服分享。 */
public final class SongShareManager {
    private static final int MAX_MID = 64;
    private static final int MAX_TITLE = 160;
    private static final int MAX_ARTIST = 160;
    private static final int MAX_ALBUM = 160;
    private static final int MAX_COVER = 1024;

    private SongShareManager() {
    }

    /** 返回当前在线、已安装模组的玩家（不含请求者本人）。 */
    public static void onRequestPlayers(Payloads.RequestSharePlayers payload,
                                        IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer player = serverPlayer(context);
            if (player == null || player.getServer() == null) {
                return;
            }
            List<Payloads.ShareTarget> players = new ArrayList<>();
            for (ServerPlayer other : player.getServer().getPlayerList().getPlayers()) {
                if (other.getUUID().equals(player.getUUID())) {
                    continue;
                }
                if (!RoomManager.isModded(other.getUUID())) {
                    continue;
                }
                players.add(new Payloads.ShareTarget(other.getUUID(),
                        other.getGameProfile().getName(), RoomManager.statusOf(other.getUUID())));
            }
            players.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
            PacketDistributor.sendToPlayer(player, new Payloads.SharePlayerList(players));
        });
    }

    /** 将歌曲定向分享给一名在线 Mod 玩家。 */
    public static void onShareToPlayer(Payloads.ShareSongToPlayer payload,
                                       IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer sender = serverPlayer(context);
            if (sender == null || sender.getServer() == null) {
                return;
            }
            Payloads.RoomSongEntry song = cleanSong(payload.song());
            if (song == null) {
                sendResult(sender, false, "歌曲信息无效");
                return;
            }
            UUID targetId = payload.target();
            if (targetId == null) {
                sendResult(sender, false, "请选择玩家");
                return;
            }
            if (targetId.equals(sender.getUUID())) {
                sendResult(sender, false, "不能把歌曲分享给自己");
                return;
            }
            ServerPlayer target = sender.getServer().getPlayerList().getPlayer(targetId);
            if (target == null) {
                sendResult(sender, false, "该玩家当前不在线");
                return;
            }
            if (!RoomManager.isModded(targetId)) {
                sendResult(sender, false, "该玩家没有安装模组");
                return;
            }
            PacketDistributor.sendToPlayer(target,
                    new Payloads.SongShare(sender.getGameProfile().getName(), song, false, false));
            sendResult(sender, true, "已分享给 " + target.getGameProfile().getName());
        });
    }

    /** 将歌曲分享给服务器上所有在线 Mod 玩家（发送者也会收到自身分享，客户端只用于成功提示）。 */
    public static void onShareToServer(Payloads.ShareSongToServer payload,
                                       IPayloadContext context) {
        context.enqueueWork(() -> {
            ServerPlayer sender = serverPlayer(context);
            if (sender == null || sender.getServer() == null) {
                return;
            }
            Payloads.RoomSongEntry song = cleanSong(payload.song());
            if (song == null) {
                sendResult(sender, false, "歌曲信息无效");
                return;
            }
            MinecraftServer server = sender.getServer();
            for (ServerPlayer other : server.getPlayerList().getPlayers()) {
                boolean self = other.getUUID().equals(sender.getUUID());
                if (!self && !RoomManager.isModded(other.getUUID())) {
                    continue;
                }
                PacketDistributor.sendToPlayer(other, new Payloads.SongShare(
                        sender.getGameProfile().getName(), song, true, self));
            }
        });
    }

    private static void sendResult(ServerPlayer player, boolean success, String message) {
        PacketDistributor.sendToPlayer(player,
                new Payloads.ShareResult(success, message == null ? "" : message));
    }

    /** 服务端不信任客户端传来的长文本，截断后再广播。 */
    static Payloads.RoomSongEntry cleanSong(Payloads.RoomSongEntry song) {
        if (song == null) {
            return null;
        }
        String mid = clip(song.mid(), MAX_MID);
        String title = clip(song.title(), MAX_TITLE);
        if (mid.isEmpty() && title.isEmpty()) {
            return null;
        }
        if (title.isEmpty()) {
            title = mid;
        }
        int duration = Math.max(0, song.durationSeconds());
        return new Payloads.RoomSongEntry(mid, title,
                clip(song.artist(), MAX_ARTIST),
                clip(song.album(), MAX_ALBUM),
                clip(song.cover(), MAX_COVER),
                duration, song.vipOnly());
    }

    private static String clip(String value, int max) {
        if (value == null) {
            return "";
        }
        String text = value.strip();
        return text.length() > max ? text.substring(0, max) : text;
    }

    private static ServerPlayer serverPlayer(IPayloadContext context) {
        return context.player() instanceof ServerPlayer player ? player : null;
    }
}

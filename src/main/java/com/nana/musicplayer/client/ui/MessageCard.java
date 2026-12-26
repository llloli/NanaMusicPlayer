package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.client.ui.MessageCenter.Decision;
import com.nana.musicplayer.client.ui.MessageCenter.Kind;
import com.nana.musicplayer.client.ui.MessageCenter.Message;
import com.nana.musicplayer.music.MusicLibrary;
import com.nana.musicplayer.music.PlayableCache;
import com.nana.musicplayer.music.SongInfo;
import io.github.ssbaxys.lumina.Lumina;
import io.github.ssbaxys.lumina.event.PointerEvent;
import io.github.ssbaxys.lumina.event.UiEvent;
import io.github.ssbaxys.lumina.geom.Insets;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.Shadow;
import io.github.ssbaxys.lumina.render.TextMetrics;
import io.github.ssbaxys.lumina.render.TextureRef;
import io.github.ssbaxys.lumina.style.State;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.Button;
import io.github.ssbaxys.lumina.widget.Widget;

import java.util.ArrayList;
import java.util.List;

/** 消息页里的一张卡片：普通文本、歌曲分享或带同意/拒接按钮的房间请求。 */
final class MessageCard extends Widget<MessageCard> {
    private static final float TITLE_FONT = 0.82f;
    private static final float TIME_FONT = 0.62f;
    private static final float BODY_FONT = 0.72f;
    private static final float SONG_TITLE_FONT = 0.8f;
    private static final float SONG_ARTIST_FONT = 0.7f;
    private static final float SHARE_FONT = 0.68f;
    private static final float ROOM_FONT = 0.72f;
    private static final float STATUS_FONT = 0.65f;
    private static final float PAD_X = 6f;
    private static final float PAD_Y = 5f;
    private static final float SECTION_GAP = 4f;
    private static final float LINE_GAP = 1f;
    private static final float COVER_SIZE = 38f;
    private static final float COVER_GAP = 6f;
    private static final float ACTION_SIZE = 10f;
    private static final float ACTION_GAP = 4f;
    private static final float ADD_BUTTON_SIZE = 14f;
    private static final float ADD_BUTTON_GAP = 4f;
    private static final float CARD_RADIUS = 5f;
    private static final int CARD_BACKGROUND = 0x0A000000;
    private static final int CARD_BACKGROUND_HOVER = 0x14000000;

    private final Message message;
    private final MessageListView owner;
    private final Button addButton;
    private boolean expanded;
    /** 当前鼠标悬停的房间请求按钮；null 表示没有。 */
    private Decision hoveredAction;

    MessageCard(Message message, boolean expanded, MessageListView owner) {
        super(null);
        this.message = message;
        this.expanded = expanded;
        this.owner = owner;
        width(Dim.FILL);
        setHitTestable(true);
        if (kind() == Kind.SONG) {
            addButton = new Button("", () -> activateSong(false));
            addButton.icon(IconTextures.ref("add.png")).iconSize(10f);
            addButton.clickSound(false);
            addButton.setFocusable(false);
            addButton.size(ADD_BUTTON_SIZE, ADD_BUTTON_SIZE);
            addButton.style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                    .set(Styles.BORDER_WIDTH, 0f)
                    .set(Styles.SHADOW, Shadow.NONE)
                    .set(Styles.PADDING, Insets.all(2f))
                    .set(Styles.RADIUS, Radii.all(4f))
                    .hovered(h -> h.set(Styles.BACKGROUND, Brush.solid(0x18000000)))
                    .pressed(p -> p.set(Styles.SCALE, 0.94f)));
            HoverTip.install(addButton, "添加歌曲到播放队列");
            addChild(addButton);
        } else {
            addButton = null;
        }
    }

    @Override
    protected void onLayout() {
        if (addButton == null) {
            return;
        }
        float header = Lumina.platform().textMetrics().lineHeight() * TITLE_FONT;
        float contentTop = PAD_Y + header + SECTION_GAP;
        addButton.measure(ADD_BUTTON_SIZE, ADD_BUTTON_SIZE);
        addButton.setBounds(width() - PAD_X - ADD_BUTTON_SIZE, contentTop,
                ADD_BUTTON_SIZE, ADD_BUTTON_SIZE);
    }

    @Override
    protected void measureContent(float maxWidth, float maxHeight) {
        TextMetrics metrics = Lumina.platform().textMetrics();
        float width = Math.max(1f, maxWidth);
        setContentSize(width, measureHeight(width, metrics));
    }

    private float measureHeight(float width, TextMetrics metrics) {
        float header = metrics.lineHeight() * TITLE_FONT;
        float height = PAD_Y + header + PAD_Y;
        Kind kind = kind();
        if (kind == Kind.TEXT) {
            if (expanded) {
                List<String> lines = wrap(metrics, message.text(), BODY_FONT,
                        Math.max(1f, width - 2f * PAD_X));
                if (!lines.isEmpty()) {
                    height += SECTION_GAP + lines.size() * step(metrics, BODY_FONT);
                }
            }
        } else if (kind == Kind.SONG) {
            float textWidth = Math.max(1f, width - 2f * PAD_X - COVER_SIZE - COVER_GAP
                    - ADD_BUTTON_SIZE - ADD_BUTTON_GAP);
            List<String> shareLines = wrap(metrics, message.text(), SHARE_FONT, textWidth);
            float textHeight = metrics.lineHeight() * SONG_TITLE_FONT + LINE_GAP
                    + metrics.lineHeight() * SONG_ARTIST_FONT;
            if (!shareLines.isEmpty()) {
                textHeight += 2f + shareLines.size() * step(metrics, SHARE_FONT);
            }
            height += SECTION_GAP + Math.max(COVER_SIZE, textHeight);
        } else if (kind == Kind.ROOM_REQUEST) {
            float actionWidth = ACTION_SIZE * 2f + ACTION_GAP;
            float textWidth = Math.max(1f,
                    width - 2f * PAD_X - actionWidth - SECTION_GAP);
            List<String> lines = wrap(metrics, message.text(), ROOM_FONT, textWidth);
            float textHeight = lines.size() * step(metrics, ROOM_FONT);
            height += SECTION_GAP + Math.max(ACTION_SIZE, textHeight);
        }
        return height;
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        canvas.fillRoundRect(0f, 0f, width(), height(), Radii.all(CARD_RADIUS),
                Brush.solid(hasState(State.HOVERED) ? CARD_BACKGROUND_HOVER : CARD_BACKGROUND));

        TextMetrics metrics = canvas.textMetrics();
        float header = metrics.lineHeight() * TITLE_FONT;
        Kind kind = kind();
        String time = rightTimeText();
        float timeWidth = metrics.width(time) * TIME_FONT;
        float timeX = width() - PAD_X - timeWidth;
        float timeY = PAD_Y + (header - metrics.lineHeight() * TIME_FONT) / 2f;
        drawScaled(canvas, time, timeX, timeY, TIME_FONT, PlayerWindow.MUTED_COLOR);

        String expandHint = kind == Kind.TEXT ? (expanded ? "·收起" : "·展开") : "";
        float hintWidth = expandHint.isEmpty() ? 0f : metrics.width(expandHint) * TITLE_FONT;
        float titleWidth = Math.max(4f, timeX - SECTION_GAP - PAD_X - hintWidth) / TITLE_FONT;
        String title = PlayerWindow.fit(metrics, message.title(), titleWidth);
        drawScaled(canvas, title, PAD_X, PAD_Y, TITLE_FONT, PlayerWindow.TEXT_COLOR);
        if (!expandHint.isEmpty()) {
            float hintX = PAD_X + metrics.width(title) * TITLE_FONT;
            drawScaled(canvas, expandHint, hintX, PAD_Y, TITLE_FONT, PlayerWindow.MUTED_COLOR);
        }

        float top = PAD_Y + header + SECTION_GAP;
        if (kind == Kind.TEXT) {
            if (expanded) {
                List<String> lines = wrap(metrics, message.text(), BODY_FONT,
                        Math.max(1f, width() - 2f * PAD_X));
                drawLines(canvas, lines, PAD_X, top, BODY_FONT, PlayerWindow.TEXT_COLOR);
            }
        } else if (kind == Kind.SONG) {
            drawCover(canvas, message.coverUrl(), PAD_X, top, COVER_SIZE);
            float textX = PAD_X + COVER_SIZE + COVER_GAP;
            float textWidth = Math.max(1f,
                    width() - PAD_X - textX - ADD_BUTTON_SIZE - ADD_BUTTON_GAP);
            String songTitle = PlayerWindow.fit(metrics, message.songTitle(),
                    textWidth / SONG_TITLE_FONT);
            drawScaled(canvas, songTitle, textX, top, SONG_TITLE_FONT, PlayerWindow.TEXT_COLOR);
            float artistY = top + metrics.lineHeight() * SONG_TITLE_FONT + LINE_GAP;
            String artist = PlayerWindow.fit(metrics, message.artist(),
                    textWidth / SONG_ARTIST_FONT);
            drawScaled(canvas, artist, textX, artistY, SONG_ARTIST_FONT, PlayerWindow.MUTED_COLOR);
            List<String> shareLines = wrap(metrics, message.text(), SHARE_FONT, textWidth);
            if (!shareLines.isEmpty()) {
                drawLines(canvas, shareLines, textX,
                        artistY + metrics.lineHeight() * SONG_ARTIST_FONT + 2f,
                        SHARE_FONT, PlayerWindow.MUTED_COLOR);
            }
        } else if (kind == Kind.ROOM_REQUEST) {
            float actionWidth = ACTION_SIZE * 2f + ACTION_GAP;
            float textWidth = Math.max(1f,
                    width() - 2f * PAD_X - actionWidth - SECTION_GAP);
            List<String> lines = wrap(metrics, message.text(), ROOM_FONT, textWidth);
            drawLines(canvas, lines, PAD_X, top, ROOM_FONT, PlayerWindow.TEXT_COLOR);

            float bodyHeight = height() - top - PAD_Y;
            float actionX = width() - PAD_X - actionWidth;
            float actionY = top + Math.max(0f, (bodyHeight - ACTION_SIZE) / 2f);
            Decision decision = message.decision() == null
                    ? Decision.PENDING : message.decision();
            boolean inviteExpired = decision == Decision.PENDING
                    && message.inviteExpired(System.currentTimeMillis());
            if (decision == Decision.PENDING && !inviteExpired) {
                TextureRef accept = IconTextures.ref("accept.png");
                if (hoveredAction == Decision.ACCEPTED) {
                    drawActionHover(canvas, actionX, actionY, 0x3046E848);
                }
                if (accept != null) {
                    canvas.drawTexture(accept, actionX, actionY, ACTION_SIZE, ACTION_SIZE,
                            0xFFFFFFFF);
                }
                float refuseX = actionX + ACTION_SIZE + ACTION_GAP;
                if (hoveredAction == Decision.DECLINED) {
                    drawActionHover(canvas, refuseX, actionY, 0x30E04C4C);
                }
                TextureRef refuse = IconTextures.ref("refuse.png");
                if (refuse != null) {
                    canvas.drawTexture(refuse, refuseX, actionY,
                            ACTION_SIZE, ACTION_SIZE, 0xFFFFFFFF);
                }
            } else {
                boolean invalidated = decision == Decision.INVALID;
                String status = inviteExpired ? "已过期"
                        : invalidated ? "已失效"
                        : decision == Decision.ACCEPTED ? "已同意" : "已拒绝";
                int color = inviteExpired || invalidated ? PlayerWindow.MUTED_COLOR
                        : decision == Decision.ACCEPTED ? 0xFF3A9D5D : 0xFFC24B4B;
                float statusWidth = metrics.width(status) * STATUS_FONT;
                float statusX = actionX + (actionWidth - statusWidth) / 2f;
                float statusY = top + Math.max(0f,
                        (bodyHeight - metrics.lineHeight() * STATUS_FONT) / 2f);
                drawScaled(canvas, status, statusX, statusY, STATUS_FONT, color);
            }
        }
    }

    @Override
    protected void handleEvent(UiEvent event) {
        if (!(event instanceof PointerEvent pointer)) {
            return;
        }
        if (event.type() == PointerEvent.MOVE) {
            hoveredAction = hoveredButtonAt(pointer.localX(), pointer.localY());
            return;
        }
        if (event.type() == PointerEvent.LEAVE) {
            hoveredAction = null;
            return;
        }
        if (event.type() != PointerEvent.CLICK || event.target() != this) {
            return;
        }
        Kind kind = kind();
        if (kind == Kind.TEXT) {
            expanded = !expanded;
            owner.setExpanded(message.id(), expanded);
            invalidateLayout();
            event.consume();
        } else if (kind == Kind.SONG) {
            activateSong(true);
            event.consume();
        } else if (kind == Kind.ROOM_REQUEST) {
            Decision decision = hoveredButtonAt(pointer.localX(), pointer.localY());
            if (decision != null) {
                hoveredAction = null;
                if (message.requestId() != null && message.requestType() != null) {
                    MusicRoomPanel.respondToRoomRequest(message.requestId(), message.requestType(),
                            decision == Decision.ACCEPTED);
                } else {
                    MessageCenter.decide(message.id(), decision);
                }
                event.consume();
            }
        }
    }

    private void activateSong(boolean playNow) {
        SongInfo song = message.songInfo();
        if (song.mid().isBlank()) {
            Toast.show(playNow ? "歌曲信息不完整，无法播放" : "歌曲信息不完整，无法加入播放队列");
            return;
        }
        // 房间内加歌统一走房间歌曲队列（是否需审批由服务端判断）；房主的“立即播放”会把歌曲
        // 加入房间列表（若尚未加入），再由本地队列立即播放。
        if (MusicRoomPanel.isMember()) {
            if (!MusicRoomPanel.canAddSongs()) {
                Toast.show("你没有添加歌曲的权限");
                return;
            }
            boolean alreadyInRoom = MusicRoomPanel.roomSongs().stream()
                    .anyMatch(roomSong -> roomSong.mid().equals(song.mid()));
            if (playNow && MusicRoomPanel.isMyRoomHost()) {
                // 房主保留本地队列作为房间播放源：先加入房间列表，再由本地队列立即播放。
                if (!canPlay(song)) {
                    return;
                }
                if (!alreadyInRoom) {
                    MusicRoomPanel.addSongToRoom(song);
                }
                MusicLibrary.get().controller().insertAfterCurrent(song, true);
                return;
            }
            if (alreadyInRoom) {
                Toast.show("这首歌已经在房间列表里了");
                return;
            }
            boolean approval = MusicRoomPanel.roomAddNeedsApproval();
            MusicRoomPanel.addSongToRoom(song);
            Toast.show(approval ? "已提交房主审批" : "已添加到房间歌曲队列");
            return;
        }
        if (playNow && !canPlay(song)) {
            return;
        }
        var controller = MusicLibrary.get().controller();
        if (!playNow && controller.queueContains(song.mid())) {
            Toast.show("歌曲已在播放队列中");
            return;
        }
        controller.insertAfterCurrent(song, playNow);
        if (!playNow) {
            Toast.show("已添加到播放队列");
        }
    }

    private static boolean canPlay(SongInfo song) {
        if (song.vipOnly() && !PlayerWindow.loggedIn()) {
            Toast.show("需要VIP哦");
            return false;
        }
        if (Boolean.FALSE.equals(PlayableCache.get(song.mid()))) {
            Toast.show("这首歌暂时无法播放");
            return false;
        }
        return true;
    }

    private Decision hoveredButtonAt(float x, float y) {
        Decision decision = message.decision() == null ? Decision.PENDING : message.decision();
        if (kind() != Kind.ROOM_REQUEST || decision != Decision.PENDING
                || message.inviteExpired(System.currentTimeMillis())) {
            return null;
        }
        return buttonAt(x, y);
    }

    /** 标题栏右侧文案；待处理邀请额外显示剩余有效期。 */
    private String rightTimeText() {
        long now = System.currentTimeMillis();
        String text = message.timeText(now);
        if (kind() == Kind.ROOM_REQUEST && message.decision() == Decision.PENDING
                && MessageCenter.REQUEST_INVITE.equals(message.requestType())
                && message.requestExpiresAt() > 0L) {
            if (message.inviteExpired(now)) {
                return text + " · 已过期";
            }
            long remainingMs = Math.max(1L, message.requestExpiresAt() - now);
            long seconds = (remainingMs + 999L) / 1000L;
            return text + " · 剩余 " + (seconds / 60L) + ":"
                    + String.format(java.util.Locale.ROOT, "%02d", seconds % 60L);
        }
        return text;
    }

    private static void drawActionHover(Canvas canvas, float x, float y, int color) {
        canvas.fillRoundRect(x - 2f, y - 2f, ACTION_SIZE + 4f, ACTION_SIZE + 4f,
                Radii.all(4f), Brush.solid(color));
    }

    private Decision buttonAt(float x, float y) {
        TextMetrics metrics = Lumina.platform().textMetrics();
        float top = PAD_Y + metrics.lineHeight() * TITLE_FONT + SECTION_GAP;
        float actionWidth = ACTION_SIZE * 2f + ACTION_GAP;
        float actionX = width() - PAD_X - actionWidth;
        float bodyHeight = height() - top - PAD_Y;
        float actionY = top + Math.max(0f, (bodyHeight - ACTION_SIZE) / 2f);
        if (y < actionY - 2f || y > actionY + ACTION_SIZE + 2f) {
            return null;
        }
        if (x >= actionX - 2f && x <= actionX + ACTION_SIZE + 2f) {
            return Decision.ACCEPTED;
        }
        float refuseX = actionX + ACTION_SIZE + ACTION_GAP;
        if (x >= refuseX - 2f && x <= refuseX + ACTION_SIZE + 2f) {
            return Decision.DECLINED;
        }
        return null;
    }

    private Kind kind() {
        return message.kind() == null ? Kind.TEXT : message.kind();
    }

    private static float step(TextMetrics metrics, float scale) {
        return metrics.lineHeight() * scale + 1f;
    }

    private static void drawLines(Canvas canvas, List<String> lines, float x, float y,
                                  float scale, int color) {
        TextMetrics metrics = canvas.textMetrics();
        float lineStep = step(metrics, scale);
        float lineY = y;
        for (String line : lines) {
            drawScaled(canvas, line, x, lineY, scale, color);
            lineY += lineStep;
        }
    }

    private static void drawScaled(Canvas canvas, String text, float x, float y,
                                   float scale, int color) {
        if (text == null || text.isEmpty()) {
            return;
        }
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(scale, scale);
        canvas.drawText(text, 0f, 0f, color, false);
        canvas.restore();
    }

    private static List<String> wrap(TextMetrics metrics, String text, float scale,
                                     float maxWidth) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return lines;
        }
        StringBuilder line = new StringBuilder();
        float lineWidth = 0f;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            i += Character.charCount(codePoint);
            if (codePoint == '\n') {
                lines.add(line.toString());
                line.setLength(0);
                lineWidth = 0f;
                continue;
            }
            String ch = new String(Character.toChars(codePoint));
            float chWidth = metrics.width(ch) * scale;
            if (line.length() > 0 && lineWidth + chWidth > maxWidth) {
                lines.add(line.toString());
                line.setLength(0);
                lineWidth = 0f;
            }
            line.append(ch);
            lineWidth += chWidth;
        }
        if (line.length() > 0) {
            lines.add(line.toString());
        }
        return lines;
    }

    private static void drawCover(Canvas canvas, String url, float x, float y, float size) {
        if (url != null && !url.isEmpty() && CoverLoader.rawTexture(url) != null) {
            PlayerWindow.drawCover(canvas, url, x, y, size);
            return;
        }
        canvas.fillRoundRect(x, y, size, size, Radii.all(5f),
                Brush.vertical(0xFFF4F4F4, 0xFFE4E4E4));
        TextureRef icon = IconTextures.ref("play.png");
        if (icon != null) {
            float iconSize = size * 0.42f;
            canvas.drawTexture(icon, x + (size - iconSize) / 2f,
                    y + (size - iconSize) / 2f, iconSize, iconSize, 0x809A9A9A);
        }
        if (url != null && !url.isEmpty()) {
            PlayerWindow.requestCover(url);
        }
    }
}

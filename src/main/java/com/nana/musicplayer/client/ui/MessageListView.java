package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.client.ui.MessageCenter.Message;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.layout.FlexLayout;
import io.github.ssbaxys.lumina.layout.Layout;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextMetrics;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.widget.Panel;
import io.github.ssbaxys.lumina.widget.ScrollPanel;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 可滚动的消息卡片列表。卡片高度随内容 / 折叠状态变化，因此不用定高的 VirtualList。 */
final class MessageListView extends ScrollPanel {
    private final Panel content;
    private final Set<String> expanded = new HashSet<>();
    private boolean empty = true;
    private String topId;

    MessageListView() {
        super(createContent());
        this.content = (Panel) content();
        width(Dim.FILL);
        height(Dim.FILL);
        style(b -> b.set(Styles.BACKGROUND, Brush.solid(0x00000000))
                .set(Styles.BORDER_WIDTH, 0f)
                .set(Styles.RADIUS, Radii.ZERO));
        // 滚动条覆盖在列表右侧，不占用内容宽度；内容自身上下各留 4px，左留 6px、右留 8px。
        setLayout(new OverlayScrollLayout());
    }

    private static Panel createContent() {
        Panel panel = Panel.box(FlexLayout.column().gap(4f));
        panel.width(Dim.FILL);
        panel.style(b -> b.set(Styles.PADDING,
                new io.github.ssbaxys.lumina.geom.Insets(4f, 8f, 4f, 6f)));
        return panel;
    }

    /** 重建全部卡片；{@code scrollTop} 用于新消息 / 首次打开时回到顶部。 */
    void setMessages(List<Message> messages, boolean scrollTop) {
        Set<String> present = new HashSet<>();
        for (Message message : messages) {
            present.add(message.id());
        }
        expanded.retainAll(present);
        content.clearChildren();
        for (Message message : messages) {
            content.addChild(new MessageCard(message, expanded.contains(message.id()), this));
        }
        empty = messages.isEmpty();
        topId = messages.isEmpty() ? null : messages.get(0).id();
        invalidateLayout();
        if (scrollTop) {
            scrollTo(0f, false);
        }
    }

    String topId() {
        return topId;
    }

    void setExpanded(String id, boolean value) {
        if (value) {
            expanded.add(id);
        } else {
            expanded.remove(id);
        }
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        if (!empty) {
            return;
        }
        TextMetrics metrics = canvas.textMetrics();
        String text = "暂无消息";
        float scale = 0.8f;
        float width = metrics.width(text) * scale;
        float height = metrics.lineHeight() * scale;
        float contentWidth = width();
        canvas.save();
        canvas.translate((contentWidth - width) / 2f,
                Math.max(padding().top() + 8f, (this.height() - height) / 2f));
        canvas.scale(scale, scale);
        canvas.drawText(text, 0f, 0f, PlayerWindow.MUTED_COLOR, false);
        canvas.restore();
    }

    /** 消息列表内容铺满滚动容器；滚动条由 ScrollPanel 覆盖绘制，不再挤出占位宽度。 */
    private final class OverlayScrollLayout implements Layout {
        @Override
        public void measure(UiElement container, float maxWidth, float maxHeight) {
            content.measure(maxWidth, Float.POSITIVE_INFINITY);
            container.setContentSize(content.measuredWidth(),
                    Math.min(content.measuredHeight(), maxHeight));
        }

        @Override
        public void arrange(UiElement container, float cx, float cy, float cw, float ch) {
            content.measure(cw, Float.POSITIVE_INFINITY);
            content.setBounds(cx, cy - scrollOffset(), cw, content.measuredHeight());
        }
    }
}

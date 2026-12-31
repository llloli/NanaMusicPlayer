package com.nana.musicplayer.client.lyric;

import java.util.List;

/**
 * 水波纹歌词的块式纵向布局。
 *
 * <p>每个歌词行是一个高度可变的块（自动换行后的正文 + 翻译行），目标位置始终按
 * 设置里的行间距排布。每个块保留自己的弹簧偏移，从而保持原先从上到下依次位移的
 * 水波观感；偏移只相对于各自的目标位置，最终都会回弹到 0，因此最终位置和块间距
 * 永远精确。高速连续切句时关闭逐行延迟并改用快速弹簧，避免位移被不断重定位后
 * 出现错乱。</p>
 */
final class LyricBlockStack {
    /** 一个歌词块；占位块的 lineIndex 为负数，不参与渲染和连续位置查找。 */
    record Block(int lineIndex, List<String> text, List<String> translation,
                 float textHeight, float translationHeight, boolean current,
                 boolean placeholder) {
        float height() {
            if (placeholder) {
                return textHeight;
            }
            float height = text.size() * textHeight;
            if (!translation.isEmpty()) {
                height += translation.size() * translationHeight + 1f;
            }
            return height;
        }

        float translationTop() {
            return text.size() * textHeight + 1f;
        }
    }

    private static final float STIFFNESS = 60f;
    private static final float DAMPING = 16f;
    private static final float STIFFNESS_FAST = 260f;
    private static final float DAMPING_FAST = 32f;
    /** 正常速度下，每一行比上一行晚启动的时间，形成从上到下的位移波。 */
    private static final float STAGGER_SEC = 0.035f;
    /** 两次切句间隔小于该值时用快速弹簧并取消逐行延迟，避免高速切句时错位。 */
    private static final long FAST_WINDOW_NANOS = 350_000_000L;

    private List<Block> blocks = List.of();
    private float[] baseTops = new float[0];
    private float[] offsets = new float[0];
    private float[] velocities = new float[0];
    private boolean[] entering = new boolean[0];
    private int currentSlot;
    private long lastUpdateNanos;
    private long transitionStartNanos;
    private long lastLineChangeNanos;
    private int lastLineIndex = Integer.MIN_VALUE;
    private boolean fast;
    private boolean lineChangedThisFrame;

    void reset() {
        blocks = List.of();
        baseTops = new float[0];
        offsets = new float[0];
        velocities = new float[0];
        entering = new boolean[0];
        currentSlot = 0;
        lastUpdateNanos = 0L;
        transitionStartNanos = 0L;
        lastLineChangeNanos = 0L;
        lastLineIndex = Integer.MIN_VALUE;
        fast = false;
        lineChangedThisFrame = false;
    }

    /**
     * 替换可见块窗口。每个块相对于自身目标顶部保留自己的偏移/速度，从而恢复
     * 从上到下的错峰滑动；目标位置始终按固定间距布局，因此块最终会精确落位。
     *
     * @param newBlocks      新的可见块列表（包含首尾占位块），从上到下排列
     * @param newCurrentSlot 当前块在列表中的下标
     * @param top            栈的顶部锚点
     * @param gap            块间距
     * @param lineIndex      当前句的行号，用于判断是否切句
     * @param now            System.nanoTime()
     * @param snap           是否直接落位（歌曲重置 / 编辑器）
     */
    void update(List<Block> newBlocks, int newCurrentSlot, float top, float gap,
                int lineIndex, long now, boolean snap) {
        float[] newTops = new float[newBlocks.size()];
        float y = top;
        for (int i = 0; i < newBlocks.size(); i++) {
            newTops[i] = y;
            y += newBlocks.get(i).height() + gap;
        }

        List<Block> oldBlocks = blocks;
        float[] oldTops = baseTops;
        float[] oldOffsets = offsets;
        boolean changed = lineIndex != lastLineIndex;
        boolean first = lastLineIndex == Integer.MIN_VALUE;
        lineChangedThisFrame = changed;

        float[] nextOffsets;
        float[] nextVelocities;
        boolean[] nextEntering;
        if (snap || first || changed) {
            nextOffsets = new float[newBlocks.size()];
            nextVelocities = new float[newBlocks.size()];
            nextEntering = new boolean[newBlocks.size()];
            if (!snap && !first && changed) {
                carryOldPositions(oldBlocks, oldTops, oldOffsets,
                        newBlocks, newTops, gap, nextOffsets);
                for (int i = 0; i < newBlocks.size(); i++) {
                    Block block = newBlocks.get(i);
                    if (!block.placeholder()
                            && Float.isNaN(displayedTop(oldBlocks, oldTops,
                                    oldOffsets, block.lineIndex()))) {
                        nextEntering[i] = true;
                    }
                }
            }
            transitionStartNanos = now;
            if (changed) {
                fast = lastLineChangeNanos > 0L
                        && now - lastLineChangeNanos < FAST_WINDOW_NANOS;
                lastLineChangeNanos = now;
            }
            lastUpdateNanos = now;
        } else {
            if (offsets.length == newBlocks.size()) {
                nextOffsets = java.util.Arrays.copyOf(offsets, offsets.length);
                nextVelocities = java.util.Arrays.copyOf(velocities, velocities.length);
                nextEntering = java.util.Arrays.copyOf(entering, entering.length);
            } else {
                nextOffsets = new float[newBlocks.size()];
                nextVelocities = new float[newBlocks.size()];
                nextEntering = new boolean[newBlocks.size()];
            }
            float dt = Math.min(0.05f,
                    Math.max(0f, (now - lastUpdateNanos) / 1_000_000_000f));
            float elapsed = Math.max(0f,
                    (now - transitionStartNanos) / 1_000_000_000f);
            if (dt > 0f) {
                lastUpdateNanos = now;
                float stiffness = fast ? STIFFNESS_FAST : STIFFNESS;
                float damping = fast ? DAMPING_FAST : DAMPING;
                for (int i = 0; i < newBlocks.size(); i++) {
                    if (!fast && elapsed < i * STAGGER_SEC) {
                        continue;
                    }
                    float acceleration = -nextOffsets[i] * stiffness;
                    nextVelocities[i] += acceleration * dt;
                    nextVelocities[i] *= (float) Math.exp(-damping * dt);
                    nextOffsets[i] += nextVelocities[i] * dt;
                    if (Math.abs(nextOffsets[i]) < 0.01f
                            && Math.abs(nextVelocities[i]) < 0.01f) {
                        nextOffsets[i] = 0f;
                        nextVelocities[i] = 0f;
                    }
                }
            }
        }

        blocks = newBlocks;
        baseTops = newTops;
        offsets = nextOffsets;
        velocities = nextVelocities;
        entering = nextEntering;
        currentSlot = newCurrentSlot;
        lastLineIndex = lineIndex;
    }

    /**
     * 把上一帧仍可见的块带到它们旧的显示位置；新出现的底部/顶部行从旧窗口外进入。
     */
    private static void carryOldPositions(List<Block> oldBlocks, float[] oldTops,
                                          float[] oldOffsets, List<Block> newBlocks,
                                          float[] newTops, float gap, float[] nextOffsets) {
        int oldMin = Integer.MAX_VALUE;
        int oldMax = Integer.MIN_VALUE;
        boolean anyOld = false;
        for (Block block : oldBlocks) {
            if (!block.placeholder()) {
                oldMin = Math.min(oldMin, block.lineIndex());
                oldMax = Math.max(oldMax, block.lineIndex());
                anyOld = true;
            }
        }
        if (!anyOld) {
            return;
        }

        boolean retained = false;
        for (int i = 0; i < newBlocks.size(); i++) {
            Block block = newBlocks.get(i);
            if (block.placeholder()) {
                continue;
            }
            float oldTop = displayedTop(oldBlocks, oldTops, oldOffsets,
                    block.lineIndex());
            if (!Float.isNaN(oldTop)) {
                nextOffsets[i] = oldTop - newTops[i];
                retained = true;
            }
        }
        if (!retained) {
            // 跳到很远的位置：不要穿过无关的歌词行动画。
            return;
        }

        float oldWindowTop = oldTops.length == 0
                ? 0f : oldTops[0] + oldOffsets[0];
        int lastOld = oldBlocks.size() - 1;
        float oldWindowBottom = lastOld < 0 ? oldWindowTop
                : oldTops[lastOld] + oldOffsets[lastOld]
                + oldBlocks.get(lastOld).height();

        float belowEntryY = oldWindowBottom + gap;
        for (int i = 0; i < newBlocks.size(); i++) {
            Block block = newBlocks.get(i);
            if (!block.placeholder() && block.lineIndex() > oldMax) {
                nextOffsets[i] = belowEntryY - newTops[i];
                belowEntryY += block.height() + gap;
            }
        }
        float aboveEntryBottom = oldWindowTop - gap;
        for (int i = newBlocks.size() - 1; i >= 0; i--) {
            Block block = newBlocks.get(i);
            if (!block.placeholder() && block.lineIndex() < oldMin) {
                float displayedTop = aboveEntryBottom - block.height();
                nextOffsets[i] = displayedTop - newTops[i];
                aboveEntryBottom = displayedTop - gap;
            }
        }
    }

    private static float displayedTop(List<Block> oldBlocks, float[] oldTops,
                                      float[] oldOffsets, int lineIndex) {
        if (oldBlocks == null || oldTops == null || oldOffsets == null) {
            return Float.NaN;
        }
        for (int i = 0; i < oldBlocks.size()
                && i < oldTops.length && i < oldOffsets.length; i++) {
            Block block = oldBlocks.get(i);
            if (!block.placeholder() && block.lineIndex() == lineIndex) {
                return oldTops[i] + oldOffsets[i];
            }
        }
        return Float.NaN;
    }

    List<Block> blocks() {
        return blocks;
    }

    Block blockAt(int slot) {
        return slot < 0 || slot >= blocks.size() ? null : blocks.get(slot);
    }

    int slotOfLine(int lineIndex) {
        for (int i = 0; i < blocks.size(); i++) {
            Block block = blocks.get(i);
            if (!block.placeholder() && block.lineIndex() == lineIndex) {
                return i;
            }
        }
        return -1;
    }

    float top(int slot) {
        return slot < 0 || slot >= baseTops.length ? 0f
                : baseTops[slot] + offsets[slot];
    }

    /** 指定槽位的目标顶部位置（不含弹簧偏移）。 */
    float targetTop(int slot) {
        return slot < 0 || slot >= baseTops.length ? 0f : baseTops[slot];
    }

    int currentSlot() {
        return currentSlot;
    }

    float currentTop() {
        return top(currentSlot);
    }

    boolean isSettled() {
        for (int i = 0; i < offsets.length; i++) {
            if (Math.abs(offsets[i]) >= 16f || Math.abs(velocities[i]) >= 60f) {
                return false;
            }
        }
        return true;
    }

    /** 上次切句时进入可见窗口的行的淡入透明度。 */
    float enterAlpha(int slot, long now, float seconds) {
        if (slot < 0 || slot >= entering.length || !entering[slot]) {
            return 1f;
        }
        float elapsed = Math.max(0f,
                (now - transitionStartNanos) / 1_000_000_000f);
        float progress = Math.max(0f, Math.min(1f, elapsed / Math.max(0.001f, seconds)));
        return progress * progress * (3f - 2f * progress);
    }

    boolean lineChangedThisFrame() {
        return lineChangedThisFrame;
    }

    float totalHeight(float gap) {
        if (blocks.isEmpty()) {
            return 0f;
        }
        float height = 0f;
        for (Block block : blocks) {
            height += block.height();
        }
        return height + gap * (blocks.size() - 1);
    }
}

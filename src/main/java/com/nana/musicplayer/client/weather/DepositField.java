package com.nana.musicplayer.client.weather;

/**
 * 某一个容器表面、某一个效果对应的沉积高度。
 *
 * <p>把横向空间分成小格，记录每格堆积高度。渲染层读取高度数组后做横向平滑，
 * 雪粒再次落在已堆积表面、风吹侵蚀等都围绕这个数据层扩展。</p>
 */
public final class DepositField {
    private static final float DEFAULT_CELL_WIDTH = 4f;

    private final float width;
    private final float maxHeight;
    private final float cellWidth;
    private final float[] heights;

    public DepositField(float width, float maxHeight) {
        this(width, maxHeight, DEFAULT_CELL_WIDTH);
    }

    public DepositField(float width, float maxHeight, float cellWidth) {
        this.width = Math.max(1f, width);
        this.maxHeight = Math.max(0f, maxHeight);
        this.cellWidth = Math.max(0.5f, cellWidth);
        int cells = Math.max(1, (int) Math.ceil(this.width / this.cellWidth));
        this.heights = new float[cells];
    }

    public void add(float x, float amount) {
        if (amount <= 0f || maxHeight <= 0f) {
            return;
        }
        int index = cellIndex(x);
        if (heights[index] >= maxHeight) {
            // 已超过上限（容器掉落后的雪坡）时不能被普通降雪重新压回上限。
            return;
        }
        heights[index] = Math.min(maxHeight, heights[index] + amount);
    }

    /** 无视最高高度限制地加厚；用于容器消失后整块落下的积雪。 */
    public void addUncapped(float x, float amount) {
        if (amount <= 0f) {
            return;
        }
        heights[cellIndex(x)] += amount;
    }

    public float heightAt(float x) {
        return heights[cellIndex(x)];
    }

    public boolean isEmpty() {
        for (float height : heights) {
            if (height > 0.01f) {
                return false;
            }
        }
        return true;
    }

    public float width() {
        return width;
    }

    public float maxHeight() {
        return maxHeight;
    }

    /** 返回一份高度数组副本，供渲染层做平滑采样。 */
    public float[] heights() {
        return heights.clone();
    }

    public float cellWidth() {
        return cellWidth;
    }

    /** 让所有高度格一起变薄；用于雪停后的缓慢融雪。 */
    public void melt(float amount) {
        if (amount <= 0f) {
            return;
        }
        for (int i = 0; i < heights.length; i++) {
            heights[i] = Math.max(0f, heights[i] - amount);
        }
    }

    /** 雨滴打在某一个横向位置时冲掉局部积雪。 */
    public void erode(float x, float amount) {
        if (amount <= 0f) {
            return;
        }
        int index = cellIndex(x);
        heights[index] = Math.max(0f, heights[index] - amount);
    }

    private int cellIndex(float x) {
        int index = (int) Math.floor(x / cellWidth);
        return Math.max(0, Math.min(heights.length - 1, index));
    }
}

package com.nana.musicplayer.client.weather;

import com.nana.musicplayer.config.MusicPlayerConfig;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 跨主界面生命周期保存的积雪状态。
 *
 * <p>容器顶面和主界面底边的雪都存在这里，主界面关闭时仍保留；客户端每个 tick 根据
 * 当前天气推进融雪，因此关着界面时雪也会慢慢变薄。容器雪按元素 id 保存，底边雪按
 * 主界面宽度分格保存；窗口尺寸变化时把高度重采样到新宽度。容器消失时顶部积雪会拆成
 * 按重力下落的小块，落地后再换算成底边高度；落下的雪块无视底边最高高度，会堆出小坡。</p>
 */
public final class SnowCover {
    public static final float CONTAINER_DEPOSIT_PER_HIT = 0.18f;
    public static final float BOTTOM_DEPOSIT_PER_HIT = 0.10f;
    public static final float RAIN_EROSION_PER_HIT = 0.10f;

    private static final float CONTAINER_CELL_WIDTH = 4f;
    private static final float BOTTOM_CELL_WIDTH = 16f;
    private static final float CONTAINER_MAX_HEIGHT = 9f;
    private static final float BOTTOM_MAX_HEIGHT = 14f;
    private static final float MELT_PER_SECOND = 0.10f;
    private static final float RAIN_MELT_PER_SECOND = 0.18f;
    private static final float CLEAR_MELT_PER_SECOND = 0.30f;
    private static final float FALL_GRAVITY = 1200f;
    private static final float MAX_FALL_CHUNK_HEIGHT = 4f;

    private static final SnowCover INSTANCE = new SnowCover();

    private final Map<String, DepositField> containerFields = new HashMap<>();
    private final List<FallingSnow> fallingSnow = new ArrayList<>();
    private final WeatherSensor sensor = new WeatherSensor();
    private DepositField bottomField;
    private long lastTickNanos;

    private SnowCover() {
    }

    public static SnowCover get() {
        return INSTANCE;
    }

    public void depositContainer(String id, float width, float x, float amount) {
        if (id == null || amount <= 0f) {
            return;
        }
        containerField(id, width).add(x, amount);
    }

    public float containerHeight(String id, float width, float x) {
        DepositField field = containerHeightsField(id, width);
        return field == null ? 0f : field.heightAt(x);
    }

    /** 雨滴打在容器顶面时，冲掉该处的一小层积雪。 */
    public void erodeContainer(String id, float width, float x, float amount) {
        if (amount <= 0f) {
            return;
        }
        DepositField field = containerHeightsField(id, width);
        if (field != null) {
            field.erode(x, amount);
        }
    }

    public float[] containerHeights(String id, float width) {
        DepositField field = containerHeightsField(id, width);
        return field == null ? null : field.heights();
    }

    public float containerCellWidth() {
        return CONTAINER_CELL_WIDTH;
    }

    public boolean hasContainerSnow(String id) {
        DepositField field = containerFields.get(id);
        return field != null && !field.isEmpty();
    }

    public void depositBottom(float width, float x, float amount) {
        if (amount <= 0f) {
            return;
        }
        bottomField(width).add(x, amount);
    }

    /** 雨滴落到主界面底边时，冲掉该处的一小层底雪。 */
    public void erodeBottom(float width, float x, float amount) {
        if (amount <= 0f || bottomField == null) {
            return;
        }
        DepositField field = bottomField(width);
        if (field != null) {
            field.erode(x, amount);
        }
    }

    public float[] bottomHeights(float width) {
        DepositField field = bottomField(width);
        return field == null ? null : field.heights();
    }

    public float bottomCellWidth() {
        return BOTTOM_CELL_WIDTH;
    }

    public boolean hasBottomSnow() {
        return bottomField != null && !bottomField.isEmpty();
    }

    public boolean hasFallingSnow() {
        return !fallingSnow.isEmpty();
    }

    public List<FallingSnow> fallingSnow() {
        return fallingSnow;
    }

    /**
     * 容器突然消失时把顶面积雪拆成小块，从容器顶面按重力下落到底边。
     * 每个小块的体积会换算成底边 16px 高度格的厚度；落点会无视底边最高高度限制，
     * 因此掉落后会在底部堆出一个小坡。小块下落期间主界面关闭也继续，落地后才写入底雪。
     */
    public void releaseContainer(WeatherContainer container, float windowWidth, float windowHeight) {
        if (container == null || windowWidth <= 1f || windowHeight <= 1f) {
            return;
        }
        DepositField field = containerFields.get(container.id());
        if (field == null) {
            return;
        }
        float targetWidth = Math.max(1f, container.width());
        if (Math.abs(field.width() - targetWidth) > 0.5f) {
            field = resample(field, targetWidth, CONTAINER_MAX_HEIGHT, CONTAINER_CELL_WIDTH);
        }
        containerFields.remove(container.id());

        float[] heights = field.heights();
        float cellWidth = field.cellWidth();
        float bottomY = windowHeight;
        long now = System.nanoTime();
        for (int i = 0; i < heights.length; i++) {
            float snowHeight = heights[i];
            if (snowHeight <= 0.05f) {
                continue;
            }
            float localX = Math.min(targetWidth, (i + 0.5f) * cellWidth);
            float worldX = container.x() + localX;
            worldX = Math.max(0f, Math.min(windowWidth, worldX));
            float baseY = container.topAtX(container.x() + localX);
            float y = baseY - snowHeight;
            while (y < baseY - 0.01f) {
                float chunkHeight = Math.min(MAX_FALL_CHUNK_HEIGHT, baseY - y);
                float targetTopY = bottomY - chunkHeight;
                float distance = Math.max(0f, targetTopY - y);
                float fallSeconds = (float) Math.sqrt(2.0 * distance / FALL_GRAVITY);
                long landAt = now + (long) (fallSeconds * 1_000_000_000.0);
                float deposit = cellWidth * chunkHeight / BOTTOM_CELL_WIDTH;
                fallingSnow.add(new FallingSnow(worldX, y, cellWidth, chunkHeight,
                        deposit, windowWidth, targetTopY, now, landAt));
                y += chunkHeight;
            }
        }
    }

    /** 每个客户端 tick 调用；先处理下落中的雪块，再在雪停后让所有雪面一起缓慢变薄。 */
    public void tick() {
        long now = System.nanoTime();
        landFallingSnow(now);
        float dt = lastTickNanos == 0L ? 0f
                : Math.min(0.5f, (now - lastTickNanos) / 1_000_000_000f);
        lastTickNanos = now;
        if (dt <= 0f) {
            return;
        }
        WeatherReading reading = WeatherDebug.choose(sensor.read());
        boolean enabled = MusicPlayerConfig.weatherEffectsEnabled();
        boolean available = reading != null && reading.available();
        float meltRate;
        if (!enabled || !available) {
            meltRate = MELT_PER_SECOND;
        } else if (reading.localSnow()) {
            meltRate = 0f;
        } else if (reading.localRain()) {
            meltRate = RAIN_MELT_PER_SECOND;
        } else if (!reading.raining() && !reading.thundering()) {
            meltRate = CLEAR_MELT_PER_SECOND;
        } else {
            meltRate = MELT_PER_SECOND;
        }
        if (meltRate <= 0f) {
            return;
        }
        float amount = dt * meltRate;
        for (DepositField field : containerFields.values()) {
            field.melt(amount);
        }
        if (bottomField != null) {
            bottomField.melt(amount);
        }
    }

    /** 离开世界时清空，避免把上个世界的积雪带到新世界。 */
    public void clear() {
        containerFields.clear();
        fallingSnow.clear();
        bottomField = null;
        lastTickNanos = 0L;
    }

    private void landFallingSnow(long now) {
        if (fallingSnow.isEmpty()) {
            return;
        }
        Iterator<FallingSnow> iterator = fallingSnow.iterator();
        while (iterator.hasNext()) {
            FallingSnow snow = iterator.next();
            if (now < snow.landAtNanos) {
                continue;
            }
            DepositField field = bottomField;
            if (field == null) {
                field = bottomField(snow.targetWidth);
            }
            if (field != null) {
                // 若期间窗口宽度变了，把落点按比例映射到当前底雪宽度，避免把底雪重采样回旧宽度。
                float landingX = snow.x / Math.max(1f, snow.targetWidth) * field.width();
                field.addUncapped(landingX, snow.deposit);
            }
            iterator.remove();
        }
    }

    private DepositField containerField(String id, float width) {
        float targetWidth = Math.max(1f, width);
        DepositField field = containerFields.get(id);
        if (field == null) {
            field = new DepositField(targetWidth, CONTAINER_MAX_HEIGHT, CONTAINER_CELL_WIDTH);
            containerFields.put(id, field);
        } else if (Math.abs(field.width() - targetWidth) > 0.5f) {
            field = resample(field, targetWidth, CONTAINER_MAX_HEIGHT, CONTAINER_CELL_WIDTH);
            containerFields.put(id, field);
        }
        return field;
    }

    private DepositField containerHeightsField(String id, float width) {
        if (!containerFields.containsKey(id)) {
            return null;
        }
        return containerField(id, width);
    }

    private DepositField bottomField(float width) {
        float targetWidth = Math.max(1f, width);
        if (bottomField == null) {
            if (targetWidth <= 1f) {
                return null;
            }
            bottomField = new DepositField(targetWidth, BOTTOM_MAX_HEIGHT, BOTTOM_CELL_WIDTH);
        } else if (Math.abs(bottomField.width() - targetWidth) > 0.5f) {
            bottomField = resample(bottomField, targetWidth, BOTTOM_MAX_HEIGHT, BOTTOM_CELL_WIDTH);
        }
        return bottomField;
    }

    private static DepositField resample(DepositField old, float newWidth, float maxHeight,
                                         float cellWidth) {
        DepositField result = new DepositField(newWidth, maxHeight, cellWidth);
        float[] heights = old.heights();
        float oldWidth = old.width();
        float oldCell = old.cellWidth();
        for (int i = 0; i < heights.length; i++) {
            float height = heights[i];
            if (height <= 0.01f) {
                continue;
            }
            float sourceX = (i + 0.5f) * oldCell;
            float destinationX = Math.max(0f, Math.min(newWidth - 0.01f,
                    sourceX / oldWidth * newWidth));
            result.addUncapped(destinationX, height);
        }
        return result;
    }

    /** 一块正在从容器顶面落向底部的积雪小块。 */
    public static final class FallingSnow {
        public final float x;
        public final float startY;
        public final float width;
        public final float height;
        public final float deposit;
        public final float targetWidth;
        public final float targetTopY;
        public final long startNanos;
        public final long landAtNanos;

        private FallingSnow(float x, float startY, float width, float height, float deposit,
                            float targetWidth, float targetTopY, long startNanos, long landAtNanos) {
            this.x = x;
            this.startY = startY;
            this.width = width;
            this.height = height;
            this.deposit = deposit;
            this.targetWidth = targetWidth;
            this.targetTopY = targetTopY;
            this.startNanos = startNanos;
            this.landAtNanos = landAtNanos;
        }

        public float topY(long nowNanos) {
            if (nowNanos >= landAtNanos) {
                return targetTopY;
            }
            float seconds = Math.max(0f, (nowNanos - startNanos) / 1_000_000_000f);
            float y = startY + 0.5f * FALL_GRAVITY * seconds * seconds;
            return Math.min(y, targetTopY);
        }
    }
}

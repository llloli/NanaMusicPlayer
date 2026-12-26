package com.nana.musicplayer.client.weather;

import io.github.ssbaxys.lumina.render.Radii;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 由主界面标签注册得到的一个可交互容器。
 *
 * <p>坐标全部是天气舞台（主窗口 `#window`）内部坐标。普通碰撞使用轴对齐矩形；
 * 带有 {@link WeatherTags#TOP_ONLY} 标签时只处理顶面，顶面会读取元素的圆角半径，
 * 在圆角范围内沿圆弧下移，碰撞、沉积和积雪渲染都遵循实际圆角形状。</p>
 */
public final class WeatherContainer {
    private static final float MAX_DEPOSIT_HEIGHT = 9f;
    private static final String SNOW_EFFECT = "snow";

    private final String id;
    private float x;
    private float y;
    private float width;
    private float height;
    private float topLeftRadius;
    private float topRightRadius;
    private boolean topOnly;
    private boolean depositAll;
    private final Set<String> depositEffects = new LinkedHashSet<>();
    private final Map<String, DepositField> deposits = new HashMap<>();

    WeatherContainer(String id) {
        this.id = id == null ? "" : id;
    }

    public String id() {
        return id;
    }

    public float x() {
        return x;
    }

    public float y() {
        return y;
    }

    public float width() {
        return width;
    }

    public float height() {
        return height;
    }

    public float left() {
        return x;
    }

    public float top() {
        return y;
    }

    public float right() {
        return x + width;
    }

    public float bottom() {
        return y + height;
    }

    public boolean topOnly() {
        return topOnly;
    }

    /**
     * 指定窗口 x 处容器顶面的 y 坐标。顶部圆角范围内顶面会沿圆弧向下偏移，
     * 碰撞、沉积和积雪渲染都使用这个值，避免把圆角外沿当成完整的矩形顶面。
     */
    public float topAtX(float windowX) {
        float local = Math.max(0f, Math.min(width, windowX - x));
        if (topLeftRadius > 0f && local < topLeftRadius) {
            float dx = local - topLeftRadius;
            return y + topLeftRadius
                    - (float) Math.sqrt(Math.max(0f, topLeftRadius * topLeftRadius - dx * dx));
        }
        if (topRightRadius > 0f && local > width - topRightRadius) {
            float dx = local - (width - topRightRadius);
            return y + topRightRadius
                    - (float) Math.sqrt(Math.max(0f, topRightRadius * topRightRadius - dx * dx));
        }
        return y;
    }

    /** 由标签扫描器调用。宽高变化时清空沉积，避免旧堆积错位。 */
    public void update(float x, float y, float width, float height,
                       boolean topOnly, boolean depositAll, Set<String> depositEffects,
                       Radii radii) {
        if (Math.abs(this.width - width) > 0.5f || Math.abs(this.height - height) > 0.5f) {
            deposits.clear();
        }
        this.x = x;
        this.y = y;
        this.width = Math.max(0f, width);
        this.height = Math.max(0f, height);
        float halfWidth = this.width * 0.5f;
        float halfHeight = this.height * 0.5f;
        float maxRadius = Math.min(halfWidth, halfHeight);
        this.topLeftRadius = radii == null ? 0f
                : Math.max(0f, Math.min(radii.topLeft(), maxRadius));
        this.topRightRadius = radii == null ? 0f
                : Math.max(0f, Math.min(radii.topRight(), maxRadius));
        this.topOnly = topOnly;
        this.depositAll = depositAll;
        this.depositEffects.clear();
        if (depositEffects != null) {
            this.depositEffects.addAll(depositEffects);
        }
    }

    public boolean allowsDeposit(String effectId) {
        return depositAll || (effectId != null && depositEffects.contains(effectId));
    }

    public void deposit(String effectId, float x, float amount, boolean selfStacking) {
        if (!allowsDeposit(effectId) || amount <= 0f) {
            return;
        }
        if (SNOW_EFFECT.equals(effectId)) {
            // 雪由跨界面生命周期持有的 SnowCover 保存，关闭再打开主界面时不会重置。
            SnowCover.get().depositContainer(id, width, x, amount);
            return;
        }
        DepositField field = deposits.computeIfAbsent(effectId,
                key -> new DepositField(Math.max(1f, width), MAX_DEPOSIT_HEIGHT));
        if (!selfStacking && field.heightAt(x) > 0.01f) {
            return;
        }
        field.add(x, amount);
    }

    public float depositHeight(String effectId, float x) {
        if (SNOW_EFFECT.equals(effectId)) {
            return SnowCover.get().containerHeight(id, width, x);
        }
        DepositField field = deposits.get(effectId);
        return field == null ? 0f : field.heightAt(x);
    }

    /** 返回沉积高度数组副本；渲染时用来生成平滑的顶部轮廓。 */
    public float[] depositHeights(String effectId) {
        if (SNOW_EFFECT.equals(effectId)) {
            return SnowCover.get().containerHeights(id, width);
        }
        DepositField field = deposits.get(effectId);
        return field == null ? null : field.heights();
    }

    public float depositCellWidth(String effectId) {
        if (SNOW_EFFECT.equals(effectId)) {
            return SnowCover.get().containerCellWidth();
        }
        DepositField field = deposits.get(effectId);
        return field == null ? 4f : field.cellWidth();
    }

    public void clearDeposits() {
        deposits.clear();
    }

    /** 是否至少有一种效果在这里留下了可见堆积。 */
    public boolean hasDeposits() {
        if (SnowCover.get().hasContainerSnow(id)) {
            return true;
        }
        for (DepositField field : deposits.values()) {
            if (!field.isEmpty()) {
                return true;
            }
        }
        return false;
    }
}

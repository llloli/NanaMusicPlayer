package com.nana.musicplayer.client.weather;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 主界面标签容器注册表。
 *
 * <p>天气管理器每次扫描标签时开始一次 update：命中的元素通过 {@link #upsert(String)}
 * 复用原容器对象，然后标记为 active。未命中的容器连续两次扫描才会被移除，避免界面
 * 重建首帧宽度尚未量出时误判；移除的容器会进入 removed 列表，由天气管理器把其顶雪
 * 转成下落雪块。</p>
 */
public final class WeatherContainerRegistry {
    private final Map<String, WeatherContainer> containers = new LinkedHashMap<>();
    private final Set<String> marked = new LinkedHashSet<>();
    private final List<WeatherContainer> active = new ArrayList<>();
    private final Map<String, Integer> missedScans = new HashMap<>();
    private final List<WeatherContainer> removed = new ArrayList<>();

    public void beginUpdate() {
        marked.clear();
        active.clear();
        removed.clear();
    }

    public WeatherContainer upsert(String id) {
        return containers.computeIfAbsent(id, WeatherContainer::new);
    }

    public void markActive(String id) {
        marked.add(id);
        missedScans.remove(id);
    }

    public void endUpdate() {
        // 刚重建界面时首帧布局可能还没量出宽高；连续两次扫描都没命中才认为容器真正消失，
        // 避免缩放/重建把顶部积雪误判成“容器消失”而掉到底边。
        Iterator<Map.Entry<String, WeatherContainer>> iterator =
                containers.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, WeatherContainer> entry = iterator.next();
            String id = entry.getKey();
            if (marked.contains(id)) {
                missedScans.remove(id);
                continue;
            }
            int missed = missedScans.getOrDefault(id, 0) + 1;
            if (missed >= 2) {
                iterator.remove();
                missedScans.remove(id);
                removed.add(entry.getValue());
            } else {
                missedScans.put(id, missed);
            }
        }
        missedScans.keySet().removeIf(id -> !containers.containsKey(id));

        active.clear();
        for (String id : marked) {
            WeatherContainer container = containers.get(id);
            if (container != null) {
                active.add(container);
            }
        }
    }

    /** 本次扫描中确认消失的容器；由 WeatherManager 取出后把顶部积雪转成下落雪块。 */
    public List<WeatherContainer> removed() {
        return removed;
    }

    /** 当前可见的容器列表；只在扫描结束后重建，粒子系统直接迭代它。 */
    public List<WeatherContainer> all() {
        return active;
    }

    /** 当前可见容器上是否有尚未清空的堆积。 */
    public boolean hasAnyDeposit() {
        for (WeatherContainer container : active) {
            if (container.hasDeposits()) {
                return true;
            }
        }
        return false;
    }

    public void clear() {
        containers.clear();
        marked.clear();
        active.clear();
        missedScans.clear();
        removed.clear();
    }
}

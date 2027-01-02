package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.client.weather.SnowCover;
import com.nana.musicplayer.client.weather.WeatherContainer;
import com.nana.musicplayer.client.weather.WeatherContainerRegistry;
import com.nana.musicplayer.client.weather.WeatherDebug;
import com.nana.musicplayer.client.weather.WeatherEngine;
import com.nana.musicplayer.client.weather.WeatherReading;
import com.nana.musicplayer.client.weather.WeatherResolver;
import com.nana.musicplayer.client.weather.WeatherSensor;
import com.nana.musicplayer.client.weather.WeatherTags;
import com.nana.musicplayer.client.weather.render.WaterFilmRenderer;
import com.nana.musicplayer.config.MusicPlayerConfig;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.layout.LayoutParams;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.style.Styles;

import java.util.HashSet;
import java.util.Set;

/**
 * 主界面天气特效的接入层。
 *
 * <p>生命周期跟随主窗口：界面构建时在 `#window` 内挂载两个绘制宿主，界面销毁时停止；
 * 缩放导致窗口重建时只重挂图层，天气引擎及其粒子状态保留。天气与昼夜来源只读客户端世界。</p>
 */
final class WeatherManager {
    private static final WeatherSensor SENSOR = new WeatherSensor();

    private static WeatherEngine engine;
    private static WeatherLayer sceneLayer;
    private static WeatherLayer overlayLayer;
    private static UiElement window;
    private static UiElement sceneHost;
    private static UiElement overlayHost;
    private static long lastFrameNanos;
    private static float sensorTimer;
    private static float containerTimer;
    private static int containerScanBoost;
    private static boolean closing;

    private WeatherManager() {
    }

    /** 主界面开始关闭时禁止把消失的容器判定成“雪掉到底部”，关闭界面应保留顶雪状态。 */
    static void beginClosing() {
        closing = true;
    }

    /** 在主窗口构建完成后调用，重新找到标签宿主并挂载两个天气层。 */
    static void attach() {
        closing = false;
        window = PlayerWindow.find("window");
        sceneHost = PlayerWindow.find("weather-scene-host");
        overlayHost = PlayerWindow.find("weather-overlay-host");
        sceneLayer = null;
        overlayLayer = null;
        if (window == null || sceneHost == null || overlayHost == null) {
            return;
        }

        sceneHost.setHitTestable(false);
        overlayHost.setHitTestable(false);
        sceneHost.clearChildren();
        overlayHost.clearChildren();

        if (engine == null) {
            engine = new WeatherEngine();
            WeatherReading reading = WeatherDebug.choose(SENSOR.read());
            engine.initialize(WeatherResolver.resolve(reading),
                    MusicPlayerConfig.weatherEffectsEnabled());
        }

        sceneLayer = new WeatherLayer(engine, false);
        overlayLayer = new WeatherLayer(engine, true);
        sceneHost.addChild(sceneLayer);
        overlayHost.addChild(overlayLayer);

        lastFrameNanos = 0L;
        sensorTimer = 0f;
        containerTimer = 0f;
        // 首帧布局完成前容器宽高可能还是 0；连续补扫几帧，避免积雪要等界面打开动画结束才出现。
        containerScanBoost = 3;
        syncLayerBounds();
        refreshContainers();
        setVisibleIfChanged(sceneHost, engine.hasSceneContent());
        setVisibleIfChanged(overlayHost, engine.hasOverlayContent());
    }

    /** 每帧在 UI 绘制前调用：采样天气、推进物理、同步图层。 */
    static void tick() {
        if (engine == null || window == null
                || sceneLayer == null || overlayLayer == null) {
            return;
        }
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 0f
                : Math.min(0.25f, (now - lastFrameNanos) / 1_000_000_000f);
        lastFrameNanos = now;

        engine.setEnabled(MusicPlayerConfig.weatherEffectsEnabled());

        sensorTimer += dt;
        if (sensorTimer >= 0.20f) {
            sensorTimer = 0f;
            WeatherReading reading = WeatherDebug.choose(SENSOR.read());
            engine.setTargets(WeatherResolver.resolve(reading));
        }

        containerTimer += dt;
        if (containerTimer >= 0.25f || containerScanBoost > 0) {
            containerTimer = 0f;
            if (containerScanBoost > 0) {
                containerScanBoost--;
            }
            refreshContainers();
        }

        engine.resize(window.width(), window.height());
        engine.tick(dt);
        syncLayerBounds();

        // 没有内容就隐藏整个宿主，避免空图层继续参与绘制和快照遮罩。
        setVisibleIfChanged(sceneHost, engine.hasSceneContent());
        setVisibleIfChanged(overlayHost, engine.hasOverlayContent());
    }

    /** 天气特效开关关闭后再彻底清理；缩放导致的重建不会调用这里。 */
    static void shutdown() {
        if (sceneLayer != null) {
            sceneLayer.setVisible(false);
        }
        if (overlayLayer != null) {
            overlayLayer.setVisible(false);
        }
        setVisibleIfChanged(sceneHost, false);
        setVisibleIfChanged(overlayHost, false);
        WaterFilmRenderer.dispose();
        engine = null;
        sceneLayer = null;
        overlayLayer = null;
        window = null;
        sceneHost = null;
        overlayHost = null;
        lastFrameNanos = 0L;
        sensorTimer = 0f;
        containerTimer = 0f;
        containerScanBoost = 0;
        closing = false;
    }

    private static void setVisibleIfChanged(UiElement element, boolean visible) {
        if (element != null && element.isVisible() != visible) {
            element.setVisible(visible);
        }
    }

    private static void syncLayerBounds() {
        if (window == null || sceneLayer == null || overlayLayer == null) {
            return;
        }
        float windowWidth = Math.max(1f, window.width());
        float windowHeight = Math.max(1f, window.height());
        syncHostBounds(sceneHost, 0f, 0f, windowWidth, windowHeight);
        syncHostBounds(overlayHost, 0f, 0f, windowWidth, windowHeight);
        syncLayerSize(sceneLayer, windowWidth, windowHeight);
        syncLayerSize(overlayLayer, windowWidth, windowHeight);

        Radii radii = window.computedStyle().get(Styles.RADIUS);
        if (radii == null || radii.isZero()) {
            radii = Radii.all(5f);
        }
        sceneLayer.clipRadii(radii);
        overlayLayer.clipRadii(radii);
    }

    /** 把天气宿主同步到窗口的精确边界。 */
    private static void syncHostBounds(UiElement host, float left, float top,
                                       float width, float height) {
        if (host == null) {
            return;
        }
        LayoutParams params = host.layoutParams();
        if (matchesPx(params.width, width) && matchesPx(params.height, height)
                && Math.abs(params.left - left) < 0.01f && Math.abs(params.top - top) < 0.01f
                && params.absolute) {
            return;
        }
        setPixelBounds(host, left, top, width, height);
    }

    private static void syncLayerSize(WeatherLayer layer, float width, float height) {
        LayoutParams params = layer.layoutParams();
        if (matchesPx(params.width, width) && matchesPx(params.height, height) && params.absolute
                && Math.abs(params.left) < 0.01f && Math.abs(params.top) < 0.01f) {
            return;
        }
        setPixelBounds(layer, 0f, 0f, width, height);
    }

    private static void setPixelBounds(UiElement element, float left, float top,
                                       float width, float height) {
        LayoutParams params = element.layoutParams();
        params.absolute = true;
        params.left = left;
        params.top = top;
        params.width = Dim.px(width);
        params.height = Dim.px(height);
        element.invalidateLayout();
    }

    private static boolean matchesPx(Dim dim, float value) {
        return dim != null && dim.kind() == Dim.Kind.PX && Math.abs(dim.value() - value) < 0.25f;
    }

    private static void refreshContainers() {
        if (engine == null || window == null) {
            return;
        }
        WeatherContainerRegistry registry = engine.containers();
        registry.beginUpdate();
        scan(window, window, registry);
        registry.endUpdate();
        if (!closing && !registry.removed().isEmpty()) {
            float windowWidth = Math.max(1f, window.width());
            float windowHeight = Math.max(1f, window.height());
            for (WeatherContainer container : registry.removed()) {
                SnowCover.get().releaseContainer(container, windowWidth, windowHeight);
            }
        }
    }

    /**
     * 扫描主窗口里的标签容器。天气宿主本身不参与扫描；窗口本体也不作为可碰撞容器。
     * 标签只是 class：weather-container / weather-top / weather-deposit / weather-deposit-*。
     */
    private static void scan(UiElement parent, UiElement origin, WeatherContainerRegistry registry) {
        if (!parent.isVisible()) {
            return;
        }
        for (UiElement child : parent.children()) {
            if (!child.isVisible()) {
                continue;
            }
            scanTags(child, origin, registry);
            scan(child, origin, registry);
        }
    }

    private static void scanTags(UiElement element, UiElement origin,
                                 WeatherContainerRegistry registry) {
        String styleClass = element.styleClass();
        if (styleClass == null || styleClass.isBlank()) {
            return;
        }
        String[] tokens = styleClass.trim().split("\\s+");
        boolean container = false;
        boolean topOnly = false;
        boolean depositAll = false;
        Set<String> depositEffects = null;
        for (String token : tokens) {
            if (WeatherTags.CONTAINER.equals(token)) {
                container = true;
            } else if (WeatherTags.TOP_ONLY.equals(token)) {
                topOnly = true;
            } else if (WeatherTags.DEPOSIT.equals(token)) {
                depositAll = true;
            } else if (token.startsWith(WeatherTags.DEPOSIT_PREFIX)
                    && token.length() > WeatherTags.DEPOSIT_PREFIX.length()) {
                if (depositEffects == null) {
                    depositEffects = new HashSet<>();
                }
                depositEffects.add(token.substring(WeatherTags.DEPOSIT_PREFIX.length()));
            }
        }
        if (!container || element.width() <= 0f || element.height() <= 0f) {
            return;
        }

        String id = element.id();
        if (id == null || id.isBlank()) {
            id = "weather-anon-" + Integer.toHexString(System.identityHashCode(element));
        }
        WeatherContainer c = registry.upsert(id);
        c.update(element.screenX() - origin.screenX(),
                element.screenY() - origin.screenY(),
                element.width(), element.height(),
                topOnly, depositAll, depositEffects,
                element.computedStyle().get(Styles.RADIUS));
        registry.markActive(id);
    }
}

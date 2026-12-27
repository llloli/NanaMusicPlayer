package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.client.weather.WeatherEngine;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.widget.Widget;

/**
 * 天气显示层。同一个引擎分别挂到主窗口的场景层和前景层：
 * 场景层绘制云、晴天白天太阳星芒/日晕和镜头光晕、压暗、底边雪和落雷；前景层绘制容器顶雪、雨雪、
 * 水花（未实现）和屏幕水痕。
 *
 * <p>天气直接在窗口上绘制。Lumina 支持无快照 SDF 圆角遮罩时，让圆角覆盖率在着色器片元阶段
 * 参与裁剪；不使用帧快照，也不经过离屏纹理。后端暂不支持时退回原有的圆角裁剪。</p>
 */
final class WeatherLayer extends Widget<WeatherLayer> {
    private final WeatherEngine engine;
    private final boolean overlay;
    private Radii clipRadii = Radii.all(5f);

    WeatherLayer(WeatherEngine engine, boolean overlay) {
        super("weather-layer");
        this.engine = engine;
        this.overlay = overlay;
        setHitTestable(false);
    }

    /** 每帧由天气管理器同步，圆角与窗口的实际 SDF 圆角保持一致。 */
    void clipRadii(Radii radii) {
        clipRadii = radii == null || radii.isZero() ? Radii.all(5f) : radii;
    }

    @Override
    protected void paintContent(Canvas canvas, float partialTick) {
        if (engine == null) {
            return;
        }
        canvas.save();
        if (canvas.supportsRoundClipShader()) {
            canvas.clipRoundRectShader(0f, 0f, width(), height(), clipRadii);
        } else {
            canvas.clipRoundRect(0f, 0f, width(), height(), clipRadii);
        }
        if (overlay) {
            engine.renderOverlay(canvas);
        } else {
            engine.renderScene(canvas);
        }
        canvas.restore();
    }
}

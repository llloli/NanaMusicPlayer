package com.nana.musicplayer.client.weather;

/**
 * 天气效果的连续强度通道。
 *
 * <p>天气状态变化时只改目标值，所有实际强度都按指数逼近目标，所以不会直接切换画面。
 * 通道也用不同时间常数表达顺序：雨停得比云散得快，水痕最后才慢慢干掉。</p>
 */
public final class WeatherChannels {
    /** 总开关；关闭时所有效果一起淡出。 */
    private final Channel master = new Channel(0.35f, 0.60f);
    private final Channel clearCloud = new Channel(3.0f, 4.0f);
    private final Channel overcastCloud = new Channel(4.0f, 6.0f);
    private final Channel dim = new Channel(2.5f, 3.5f);
    private final Channel rain = new Channel(1.2f, 0.9f);
    private final Channel snow = new Channel(1.4f, 1.0f);
    private final Channel lightning = new Channel(0.3f, 0.7f);
    private final Channel wind = new Channel(2.5f, 3.2f);
    /** 水痕的下降时间故意长很多：雨停以后还要慢慢流淌、蒸发。 */
    private final Channel waterFilm = new Channel(1.4f, 12.0f);
    /** 昼夜切换用短过渡；正常黄昏/黎明由采样器连续变化，这里只抹平 /time 跳变。 */
    private final Channel night = new Channel(1.2f, 1.2f);

    /**
     * 首次创建天气引擎时调用：天气通道直接对齐当前天气，总开关从 0 淡入，
     * 避免打开窗口时先看到一段“晴天转雨”的过程。
     */
    public void initialize(WeatherTargets targets, boolean enabled) {
        clearCloud.setCurrent(targets.clearCloud());
        overcastCloud.setCurrent(targets.overcastCloud());
        dim.setCurrent(targets.dim());
        rain.setCurrent(targets.rain());
        snow.setCurrent(targets.snow());
        lightning.setCurrent(targets.lightning());
        wind.setCurrent(targets.wind());
        waterFilm.setCurrent(targets.waterFilm());
        night.setCurrent(targets.night());

        setTargets(targets);
        master.setCurrent(0f);
        master.setTarget(enabled ? 1f : 0f);
    }

    public void setTargets(WeatherTargets targets) {
        clearCloud.setTarget(targets.clearCloud());
        overcastCloud.setTarget(targets.overcastCloud());
        dim.setTarget(targets.dim());
        rain.setTarget(targets.rain());
        snow.setTarget(targets.snow());
        lightning.setTarget(targets.lightning());
        wind.setTarget(targets.wind());
        waterFilm.setTarget(targets.waterFilm());
        night.setTarget(targets.night());
    }

    public void setEnabled(boolean enabled) {
        master.setTarget(enabled ? 1f : 0f);
    }

    public void tick(float dt) {
        master.update(dt);
        clearCloud.update(dt);
        overcastCloud.update(dt);
        dim.update(dt);
        rain.update(dt);
        snow.update(dt);
        lightning.update(dt);
        wind.update(dt);
        waterFilm.update(dt);
        night.update(dt);
    }

    public float master() {
        return master.current();
    }

    /** 晴天云：在阴云存在时被压掉，避免晴天薄云和阴天厚云同时铺满。 */
    public float clearCloudWeight() {
        return master.current * clearCloud.current() * (1f - overcastCloud.current());
    }

    public float overcastCloudWeight() {
        return master.current * overcastCloud.current();
    }

    public float dimWeight() {
        return master.current * dim.current();
    }

    /** 降水要等云层先压上来，所以与阴云强度相乘。 */
    public float rainWeight() {
        return master.current * rain.current() * smooth(overcastCloud.current());
    }

    /** 下雨同时打雷时雨量额外增加 30%；雷暴通道平滑上升，雨量也跟着平滑增加。 */
    public float rainAmountBoost() {
        return 1f + 0.30f * smooth(lightning.current());
    }

    /** 包含雷暴增益的雨量强度；仅用于雨滴发射/上限和依赖雨量的水痕生成。 */
    public float rainAmount() {
        return rainWeight() * rainAmountBoost();
    }

    public float snowWeight() {
        return master.current * snow.current() * smooth(overcastCloud.current());
    }

    /** 落雷不依赖降水，只受总开关和雷电通道控制。 */
    public float lightningWeight() {
        return master.current * lightning.current();
    }

    public float windWeight() {
        return master.current * wind.current();
    }

    public float waterFilmWeight() {
        return master.current * waterFilm.current();
    }

    /** 当前夜晚程度；0 为白天，1 为深夜，供夜晚压暗晴天云层、并隐藏白天太阳光效和镜头光晕。 */
    public float nightFactor() {
        return night.current();
    }

    private static float smooth(float t) {
        float x = clamp01(t);
        return x * x * (3f - 2f * x);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    /** 单条 0..1 强度通道，上升和下降使用不同时间常数。 */
    private static final class Channel {
        private float current;
        private float target;
        private final float riseTau;
        private final float fallTau;

        private Channel(float riseTau, float fallTau) {
            this.riseTau = riseTau;
            this.fallTau = fallTau;
        }

        void setCurrent(float value) {
            current = clamp01(value);
        }

        void setTarget(float value) {
            target = clamp01(value);
        }

        float current() {
            return current;
        }

        void update(float dt) {
            float diff = target - current;
            if (Math.abs(diff) < 0.0005f) {
                current = target;
                return;
            }
            float tau = diff > 0f ? riseTau : fallTau;
            float k = 1f - (float) Math.exp(-Math.max(0f, dt) / Math.max(0.001f, tau));
            current = clamp01(current + diff * k);
            if (Math.abs(target - current) < 0.0005f) {
                current = target;
            }
        }
    }
}

package com.nana.musicplayer.client.weather.water;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 屏幕水痕的双层粒子模拟。
 *
 * <p>镜头水滴与玻璃水滴各自维护位置、速度、半径、等效体积质量、生命周期、表面张力、
 * 钉扎阈值和局部湿润程度，互不混合。两者都会在接触后融合；融合时不是瞬间改半径，
 * 而是在 {@link LensMerge}/{@link GlassMerge} 中按质量加权位置/速度，并在若干帧内
 * 平滑过渡到体积守恒的目标半径。镜头水滴数量更多、尺寸差异更大，玻璃水滴则围绕聚集
 * 中心生成，并通过融合、生长和重力滑落形成水痕。</p>
 *
 * <p>简化的运动模型为 {@code m dv/dt = m g - γ v + F_surface}：g 是屏幕空间向下的重力，
 * γ 是水滴阻尼，F_surface 用“钉扎半径阈值 + 额外表面张力阻尼”近似。小水滴会长时间
 * 附着；只有半径超过钉扎阈值或位于已有湿润痕迹上时才开始滑动。</p>
 *
 * <p>另有大量静态装饰水珠：体积更小、高度更扁，不参与下落/生命周期/彼此融合，
 * 只有滑动的镜头或玻璃水滴撞到它们时才吸收其质量，并缓慢补回目标密度。</p>
 */
public final class WaterFilmSimulation {
    /** 与着色器里的 MAX_DROPS 保持一致。 */
    public static final int LENS_CAPACITY = 192;
    /** 与着色器里的 MAX_DROPS 保持一致。 */
    public static final int GLASS_CAPACITY = 256;
    /** 静态装饰水珠；独立高度场缓存，不受滑动数量循环影响。 */
    public static final int STATIC_CAPACITY = 2048;
    public static final int WETNESS_SIZE = WetnessGrid.SIZE;
    public static final int MIST_SIZE = MistGrid.SIZE;

    // 1080p 基准数量；4K 屏幕按面积放大到 2 倍，避免固定水珠在 4K 上过于稀疏。
    private static final int LENS_BASE_TARGET = 84;
    private static final int GLASS_BASE_TARGET = 112;
    private static final int STATIC_BASE_TARGET = 600;
    private static final float STATIC_SPAWN_RATE = 24f;

    // 生成权重 小:中:大 = 60:80:5，归一化后约为 41.38% / 55.17% / 3.45%。
    private static final float SMALL_CUTOFF = 60f / 145f;
    private static final float MEDIUM_CUTOFF = 140f / 145f;

    // 融合会持续减少水珠数量；提高补充速度，保证固定水珠密度不被融合拉低。
    private static final float LENS_SPAWN_RATE = 10f;
    private static final float GLASS_SPAWN_RATE = 10f;
    private static final float LENS_GRAVITY = 0.35f;
    private static final float GLASS_GRAVITY = 0.55f;
    private static final float LENS_BASE_DRAG = 1.7f;
    private static final float GLASS_BASE_DRAG = 1.15f;

    private static final float MAX_GLASS_RADIUS = 0.020f;
    private static final float GLASS_GROWTH_RATE = 0.00003f;

    private final Random random;
    private final List<LensDroplet> lensDrops = new ArrayList<>();
    private final List<LensMerge> lensMerges = new ArrayList<>();
    private final List<GlassDroplet> glassDrops = new ArrayList<>();
    private final List<GlassMerge> merges = new ArrayList<>();
    private final List<StaticBead> staticBeads = new ArrayList<>();
    private final WetnessGrid wetness = new WetnessGrid();
    private final MistGrid mist = new MistGrid();

    private final float[] lensClusterX = new float[5];
    private final float[] lensClusterY = new float[5];
    private final float[] glassClusterX = new float[6];
    private final float[] glassClusterY = new float[6];
    private final float[] staticClusterX = new float[8];
    private final float[] staticClusterY = new float[8];

    private float aspect = 1f;
    private float time;
    private int lensTarget = LENS_BASE_TARGET;
    private int glassTarget = GLASS_BASE_TARGET;
    private int staticTarget = STATIC_BASE_TARGET;
    private float lensSpawnCarry;
    private float glassSpawnCarry;
    private float staticSpawnCarry;
    private long staticRevision;
    private boolean initialized;

    public WaterFilmSimulation(long seed) {
        this.random = new Random(seed);
    }

    public boolean initialized() {
        return initialized;
    }

    public float aspect() {
        return aspect;
    }

    public float time() {
        return time;
    }

    /**
     * 按主画面像素面积调整目标水珠数量。4K 屏幕至少需要两倍于 1080p 的水珠密度，
     * 否则固定微珠会显得明显稀疏；数量上限由 {@link #LENS_CAPACITY} 控制。
     */
    public void setResolution(int pixelWidth, int pixelHeight) {
        if (pixelWidth <= 0 || pixelHeight <= 0) {
            return;
        }
        float areaScale = (float) Math.sqrt(
                (pixelWidth * (double) pixelHeight) / (1920.0 * 1080.0));
        float scale = clamp(areaScale, 1f, 2f);
        lensTarget = Math.min(LENS_CAPACITY, Math.round(LENS_BASE_TARGET * scale));
        glassTarget = Math.min(GLASS_CAPACITY, Math.round(GLASS_BASE_TARGET * scale));
        staticTarget = Math.min(STATIC_CAPACITY, Math.round(STATIC_BASE_TARGET * scale));
    }

    public int lensCount() {
        return lensDrops.size();
    }

    public int glassCount() {
        return glassDrops.size();
    }

    public int staticBeadCount() {
        return staticBeads.size();
    }

    /** 静态水珠集合发生变化时递增；渲染器据此决定是否刷新静态高度缓存。 */
    public long staticRevision() {
        return staticRevision;
    }

    public void initialize(float screenAspect) {
        if (!(screenAspect > 0.05f) || !Float.isFinite(screenAspect)) {
            return;
        }
        aspect = screenAspect;
        time = 0f;
        lensDrops.clear();
        lensMerges.clear();
        glassDrops.clear();
        merges.clear();
        staticBeads.clear();
        wetness.clear();
        mist.clear();
        lensSpawnCarry = 0f;
        glassSpawnCarry = 0f;
        staticSpawnCarry = 0f;
        staticRevision++;

        for (int i = 0; i < lensClusterX.length; i++) {
            lensClusterX[i] = aspect * (0.12f + 0.76f * random.nextFloat());
            lensClusterY[i] = 0.10f + 0.80f * random.nextFloat();
        }
        for (int i = 0; i < glassClusterX.length; i++) {
            glassClusterX[i] = aspect * (0.12f + 0.76f * random.nextFloat());
            glassClusterY[i] = 0.10f + 0.80f * random.nextFloat();
        }
        for (int i = 0; i < staticClusterX.length; i++) {
            staticClusterX[i] = aspect * (0.10f + 0.80f * random.nextFloat());
            staticClusterY[i] = 0.08f + 0.84f * random.nextFloat();
        }

        // 初始直接铺满目标数量，避免打开界面后等待几秒才补齐固定水珠。
        for (int i = 0; i < lensTarget; i++) {
            // 初始种群强制保留 3 颗大镜头水滴，保证每次打开都能看到明显的大透镜与景深差异；
            // 其余仍按既定概率随机生成微珠/中等水滴/大水滴。
            spawnLens(i < 1);
        }
        for (int i = 0; i < glassTarget; i++) {
            spawnGlass();
        }
        for (int i = 0; i < staticTarget; i++) {
            spawnStaticBead();
        }
        staticRevision++;
        initialized = true;
    }

    public void update(float dt, float screenAspect) {
        if (dt <= 0f || !(screenAspect > 0.05f) || !Float.isFinite(screenAspect)) {
            return;
        }
        if (!initialized) {
            initialize(screenAspect);
        } else if (Math.abs(screenAspect - aspect) > 0.002f) {
            rescaleAspect(screenAspect);
        }
        time += dt;
        mist.decay(dt);
        updateLens(dt);
        updateGlass(dt);
        absorbStaticBeads();
        updateStaticBeads(dt);
    }

    /** 屏幕尺寸变化时把已有横向位置、聚集中心按比例缩放，保持水珠相对分布。 */
    private void rescaleAspect(float newAspect) {
        float ratio = newAspect / Math.max(0.001f, aspect);
        for (LensDroplet drop : lensDrops) {
            drop.x = clamp(drop.x * ratio, drop.radius, newAspect - drop.radius);
        }
        for (GlassDroplet drop : glassDrops) {
            drop.x = clamp(drop.x * ratio, drop.radius, newAspect - drop.radius);
        }
        for (StaticBead bead : staticBeads) {
            bead.x = clamp(bead.x * ratio, bead.radius + 0.003f,
                    newAspect - bead.radius - 0.003f);
        }
        for (int i = 0; i < lensClusterX.length; i++) {
            lensClusterX[i] = clamp(lensClusterX[i] * ratio, 0f, newAspect);
        }
        for (int i = 0; i < glassClusterX.length; i++) {
            glassClusterX[i] = clamp(glassClusterX[i] * ratio, 0f, newAspect);
        }
        for (int i = 0; i < staticClusterX.length; i++) {
            staticClusterX[i] = clamp(staticClusterX[i] * ratio, 0f, newAspect);
        }
        staticRevision++;
        aspect = newAspect;
    }

    // ---------------------------------------------------------------- 镜头水滴

    private void updateLens(float dt) {
        for (LensDroplet drop : lensDrops) {
            if (!drop.alive || drop.merging) {
                continue;
            }
            drop.age += dt;
            if (drop.age >= drop.life) {
                drop.alive = false;
                continue;
            }
            if (drop.absorbedMass > 0f) {
                // 静态珠子质量按阻尼方式平滑并入，避免吸收瞬间半径跳变。
                float take = drop.absorbedMass * Math.min(1f, dt * 7f);
                drop.mass += take;
                drop.absorbedMass -= take;
                drop.radius = (float) Math.cbrt(drop.mass);
            }
            if (!drop.sliding) {
                if (drop.age > drop.pinAge && drop.radius > drop.pinRadius) {
                    drop.sliding = true;
                }
            }
            if (!drop.sliding) {
                drop.vx = 0f;
                drop.vy = 0f;
                continue;
            }
            // 镜头水滴同样服从简化重力模型；表面张力在这里表现为额外阻尼。
            float oldX = drop.x;
            float oldY = drop.y;
            drop.vy += LENS_GRAVITY * dt;
            drop.vx += (random.nextFloat() - 0.5f) * 0.035f * dt;
            float drag = LENS_BASE_DRAG + drop.surfaceTension * 0.5f;
            float damp = (float) Math.exp(-drag * dt);
            drop.vx *= damp;
            drop.vy *= damp;
            drop.x = clamp(drop.x + drop.vx * dt, drop.radius, aspect - drop.radius);
            drop.y += drop.vy * dt;

            // 镜头滑落同样留下一条更淡的薄水痕；湿润场统一由玻璃层渲染。
            float lensDeposit = 0.038f
                    * clamp(drop.radius / 0.006f, 0.6f, 2.0f);
            wetness.depositSegment(oldX, oldY, drop.x, drop.y,
                    drop.radius, lensDeposit, aspect);
            float lensMist = 0.16f
                    * clamp(drop.radius / 0.008f, 0.6f, 1.6f);
            mist.depositSegment(oldX, oldY, drop.x, drop.y,
                    drop.radius, lensMist, aspect);

            if (drop.y > 1f + drop.radius) {
                drop.alive = false;
            }
        }
        // 镜头水滴也会在接触时融合；先推进已有融合，再检测新的接触。
        for (int i = 0; i < lensMerges.size(); ) {
            LensMerge merge = lensMerges.get(i);
            if (merge.advance(dt)) {
                lensMerges.remove(i);
            } else {
                i++;
            }
        }
        detectLensMerges();
        lensDrops.removeIf(drop -> !drop.alive);
        if (lensDrops.size() < lensTarget) {
            lensSpawnCarry = Math.min(2f, lensSpawnCarry + dt * LENS_SPAWN_RATE);
            while (lensSpawnCarry >= 1f && lensDrops.size() < lensTarget) {
                spawnLens();
                lensSpawnCarry -= 1f;
            }
        } else {
            lensSpawnCarry = 0f;
        }
    }

    private void detectLensMerges() {
        for (int i = 0; i < lensDrops.size(); i++) {
            LensDroplet a = lensDrops.get(i);
            if (!a.alive || a.merging) {
                continue;
            }
            for (int j = i + 1; j < lensDrops.size(); j++) {
                LensDroplet b = lensDrops.get(j);
                if (!b.alive || b.merging) {
                    continue;
                }
                // 镜头层优先保留细密微珠：两颗微小水珠不做 CPU 质量融合，
                // 只在大颗/中颗镜头水滴碰到时吸收，避免微珠互相吞成大片大水滴。
                if (a.radius < 0.0032f && b.radius < 0.0032f) {
                    continue;
                }
                // 两颗中等镜头珠也不互相吞并，保住中水珠数量；只有大镜头珠继续吸收。
                if (a.radius >= 0.0032f && b.radius >= 0.0032f
                        && a.radius < 0.0065f && b.radius < 0.0065f) {
                    continue;
                }
                float dx = a.x - b.x;
                float dy = a.y - b.y;
                float contact = (a.radius + b.radius) * 0.88f;
                if (dx * dx + dy * dy < contact * contact) {
                    lensMerges.add(new LensMerge(a, b, LENS_GRAVITY));
                    break;
                }
            }
        }
    }

    private void spawnLens() {
        spawnLens(false);
    }

    private void spawnLens(boolean forceLarge) {
        if (lensDrops.size() >= LENS_CAPACITY) {
            return;
        }
        float roll = random.nextFloat();
        float radius;
        float life;
        if (forceLarge) {
            radius = 0.012f + 0.008f * random.nextFloat();
            life = 45f + 55f * random.nextFloat();
        } else if (roll < SMALL_CUTOFF) {
            radius = 0.0010f + 0.0020f * random.nextFloat();
            life = 120f + 120f * random.nextFloat();
        } else if (roll < MEDIUM_CUTOFF) {
            radius = 0.0032f + 0.0033f * random.nextFloat();
            life = 90f + 90f * random.nextFloat();
        } else {
            radius = 0.008f + 0.010f * random.nextFloat();
            life = 45f + 55f * random.nextFloat();
        }
        boolean clustered = random.nextFloat() < 0.50f;
        float x;
        float y;
        if (clustered) {
            int cluster = random.nextInt(lensClusterX.length);
            x = lensClusterX[cluster] + (float) random.nextGaussian() * aspect * 0.035f;
            y = lensClusterY[cluster] + (float) random.nextGaussian() * 0.075f;
        } else {
            x = random.nextFloat() * aspect;
            y = random.nextFloat();
        }

        LensDroplet drop = new LensDroplet();
        drop.radius = radius;
        drop.mass = radius * radius * radius;
        drop.x = clamp(x, radius + 0.01f, aspect - radius - 0.01f);
        drop.y = clamp(y, radius + 0.01f, 1f - radius - 0.01f);
        drop.aspect = 0.80f + 0.50f * random.nextFloat();
        drop.wobblePhase = random.nextFloat() * (float) Math.PI * 2f;
        if (radius >= 0.0038f) {
            drop.wobbleAmount = 0.08f + 0.16f * random.nextFloat();
            if (random.nextFloat() < 0.45f) {
                drop.lobeRadius = 0.36f + 0.18f * random.nextFloat();
            }
        }
        drop.age = 0f;
        drop.life = life;
        drop.surfaceTension = 0.20f + 0.60f * random.nextFloat();
        drop.pinRadius = 0.007f + 0.010f * drop.surfaceTension;
        drop.pinAge = 1f + 8f * random.nextFloat();
        drop.sliding = drop.radius > drop.pinRadius * 1.15f && random.nextFloat() < 0.15f;
        lensDrops.add(drop);
    }

    // ---------------------------------------------------------------- 玻璃水滴

    private void updateGlass(float dt) {
        wetness.decay(dt);

        // 先推进非融合水珠的物理；融合中的两颗水珠由 GlassMerge 负责推进。
        for (GlassDroplet drop : glassDrops) {
            if (!drop.alive || drop.merging) {
                continue;
            }
            drop.age += dt;
            if (drop.age >= drop.life) {
                drop.alive = false;
                continue;
            }
            if (drop.absorbedMass > 0f) {
                // 和镜头层一致：质量分帧并入；达到最大半径后不再继续长胖。
                float take = drop.absorbedMass * Math.min(1f, dt * 7f);
                drop.mass += take;
                drop.absorbedMass -= take;
                float maxMass = MAX_GLASS_RADIUS * MAX_GLASS_RADIUS * MAX_GLASS_RADIUS;
                if (drop.mass >= maxMass) {
                    drop.mass = maxMass;
                    drop.absorbedMass = 0f;
                }
                drop.radius = (float) Math.cbrt(drop.mass);
            }
            drop.localWetness = wetness.sample(drop.x, drop.y, aspect);

            if (!drop.sliding) {
                // 小水滴在附着期间持续凝聚增长；增长到阈值或被融合变大后再滑落。
                drop.radius = Math.min(MAX_GLASS_RADIUS,
                        drop.radius + GLASS_GROWTH_RATE * dt);
                drop.mass = drop.radius * drop.radius * drop.radius;
                if (drop.wobbleAmount <= 0.001f && drop.radius > 0.0032f) {
                    // 凝聚长大后从微珠过渡为不规则水珠，避免静止水滴始终是正圆。
                    drop.wobblePhase = random.nextFloat() * (float) Math.PI * 2f;
                    drop.wobbleAmount = 0.06f + 0.16f * random.nextFloat();
                    if (random.nextFloat() < 0.45f) {
                        drop.lobeRadius = 0.36f + 0.18f * random.nextFloat();
                    }
                }
                float effectivePin = drop.pinRadius * (1f - 0.35f * drop.localWetness);
                if (drop.age > drop.pinAge && drop.radius > effectivePin) {
                    drop.sliding = true;
                }
            }

            if (!drop.sliding) {
                drop.vx = 0f;
                drop.vy = 0f;
                continue;
            }

            // m dv/dt = m g - γ v + F_surface：表面张力在这里近似为额外阻尼和钉扎阈值。
            float oldX = drop.x;
            float oldY = drop.y;
            drop.vy += GLASS_GRAVITY * dt;
            drop.vx += (random.nextFloat() - 0.5f) * 0.045f * dt;
            float drag = GLASS_BASE_DRAG + drop.surfaceTension * 0.75f;
            float damp = (float) Math.exp(-drag * dt);
            drop.vx *= damp;
            drop.vy *= damp;
            drop.x = clamp(drop.x + drop.vx * dt, drop.radius, aspect - drop.radius);
            drop.y += drop.vy * dt;

            float deposit = 0.080f * clamp(drop.radius / 0.0045f, 0.6f, 2.2f);
            wetness.depositSegment(oldX, oldY, drop.x, drop.y,
                    drop.radius, deposit, aspect);
            float glassMist = 0.16f
                    * clamp(drop.radius / 0.008f, 0.6f, 1.6f);
            mist.depositSegment(oldX, oldY, drop.x, drop.y,
                    drop.radius, glassMist, aspect);

            if (drop.y > 1f + drop.radius) {
                drop.alive = false;
            }
        }

        // 推进已经开始的融合；完成后移除被吞并的小水滴。
        for (int i = 0; i < merges.size(); ) {
            GlassMerge merge = merges.get(i);
            if (merge.advance(dt)) {
                merges.remove(i);
            } else {
                i++;
            }
        }

        detectMerges();
        glassDrops.removeIf(drop -> !drop.alive);

        if (glassDrops.size() < glassTarget) {
            glassSpawnCarry = Math.min(2f, glassSpawnCarry + dt * GLASS_SPAWN_RATE);
            while (glassSpawnCarry >= 1f && glassDrops.size() < glassTarget) {
                spawnGlass();
                glassSpawnCarry -= 1f;
            }
        } else {
            glassSpawnCarry = 0f;
        }
    }

    private void detectMerges() {
        for (int i = 0; i < glassDrops.size(); i++) {
            GlassDroplet a = glassDrops.get(i);
            if (!a.alive || a.merging) {
                continue;
            }
            for (int j = i + 1; j < glassDrops.size(); j++) {
                GlassDroplet b = glassDrops.get(j);
                if (!b.alive || b.merging) {
                    continue;
                }
                // 中玻璃珠之间不继续吞并，避免中水珠刚增加就被融合成大片大水滴；
                // 微小珠仍会向中等/大颗汇聚，玻璃层的融合特性保留。
                if (a.radius >= 0.0032f && b.radius >= 0.0032f
                        && a.radius < 0.0060f && b.radius < 0.0060f) {
                    continue;
                }
                float dx = a.x - b.x;
                float dy = a.y - b.y;
                float contact = (a.radius + b.radius) * 0.86f;
                if (dx * dx + dy * dy < contact * contact) {
                    merges.add(new GlassMerge(a, b, GLASS_GRAVITY));
                    break;
                }
            }
        }
    }

    private void spawnGlass() {
        if (glassDrops.size() >= GLASS_CAPACITY) {
            return;
        }
        float roll = random.nextFloat();
        float radius;
        float life;
        if (roll < SMALL_CUTOFF) {
            radius = 0.0011f + 0.0017f * random.nextFloat();
            life = 120f + 100f * random.nextFloat();
        } else if (roll < MEDIUM_CUTOFF) {
            radius = 0.0032f + 0.0028f * random.nextFloat();
            life = 80f + 80f * random.nextFloat();
        } else {
            radius = 0.008f + 0.010f * random.nextFloat();
            life = 50f + 55f * random.nextFloat();
        }
        boolean clustered = random.nextFloat() < 0.55f;
        float x;
        float y;
        if (clustered) {
            int cluster = random.nextInt(glassClusterX.length);
            x = glassClusterX[cluster] + (float) random.nextGaussian() * aspect * 0.030f;
            y = glassClusterY[cluster] + (float) random.nextGaussian() * 0.060f;
        } else {
            x = random.nextFloat() * aspect;
            y = random.nextFloat();
        }

        GlassDroplet drop = new GlassDroplet();
        drop.radius = radius;
        drop.mass = radius * radius * radius;
        drop.x = clamp(x, radius + 0.01f, aspect - radius - 0.01f);
        drop.y = clamp(y, radius + 0.01f, 1f - radius - 0.01f);
        drop.aspect = 0.78f + 0.55f * random.nextFloat();
        drop.wobblePhase = random.nextFloat() * (float) Math.PI * 2f;
        if (radius >= 0.0032f) {
            drop.wobbleAmount = 0.08f + 0.18f * random.nextFloat();
            if (random.nextFloat() < 0.50f) {
                drop.lobeRadius = 0.36f + 0.18f * random.nextFloat();
            }
        }
        drop.age = 0f;
        drop.life = life;
        drop.surfaceTension = 0.25f + 0.50f * random.nextFloat();
        drop.pinRadius = 0.0040f + 0.0050f * drop.surfaceTension;
        drop.pinAge = 0.5f + 12f * random.nextFloat();
        drop.sliding = drop.radius > drop.pinRadius * 1.10f && random.nextFloat() < 0.20f;
        glassDrops.add(drop);
    }

    // ---------------------------------------------------------------- 静态装饰水珠

    /**
     * 只让正在滑动的镜头/玻璃水滴吸收静态装饰水珠。静态水珠之间不互相融合，
     * 也不产生水痕；质量会先进入运动水滴的待吸收质量，再平滑并入半径。
     */
    private void absorbStaticBeads() {
        if (staticBeads.isEmpty()) {
            return;
        }
        for (StaticBead bead : staticBeads) {
            if (!bead.alive) {
                continue;
            }
            boolean absorbed = false;
            for (LensDroplet drop : lensDrops) {
                if (!drop.alive || drop.merging || !drop.sliding) {
                    continue;
                }
                float dx = drop.x - bead.x;
                float dy = drop.y - bead.y;
                float contact = (drop.radius + bead.radius) * 0.96f;
                if (dx * dx + dy * dy < contact * contact) {
                    drop.absorbedMass += bead.mass;
                    absorbed = true;
                    break;
                }
            }
            if (!absorbed) {
                for (GlassDroplet drop : glassDrops) {
                    if (!drop.alive || drop.merging || !drop.sliding) {
                        continue;
                    }
                    float dx = drop.x - bead.x;
                    float dy = drop.y - bead.y;
                    float contact = (drop.radius + bead.radius) * 0.96f;
                    if (dx * dx + dy * dy < contact * contact) {
                        drop.absorbedMass += bead.mass;
                        absorbed = true;
                        break;
                    }
                }
            }
            if (absorbed) {
                bead.alive = false;
                staticRevision++;
            }
        }
        staticBeads.removeIf(bead -> !bead.alive);
    }

    /** 补回被运动水滴吸收的静态珠子；它们始终留在原地，不会下落。 */
    private void updateStaticBeads(float dt) {
        if (staticBeads.size() < staticTarget) {
            staticSpawnCarry = Math.min(2f,
                    staticSpawnCarry + dt * STATIC_SPAWN_RATE);
            while (staticSpawnCarry >= 1f && staticBeads.size() < staticTarget) {
                spawnStaticBead();
                staticSpawnCarry -= 1f;
                staticRevision++;
            }
        } else {
            staticSpawnCarry = 0f;
        }
    }

    private void spawnStaticBead() {
        if (staticBeads.size() >= STATIC_CAPACITY) {
            return;
        }
        float roll = random.nextFloat();
        float radius;
        if (roll < 0.80f) {
            radius = 0.0009f + 0.0006f * random.nextFloat();
        } else if (roll < 0.97f) {
            radius = 0.0015f + 0.0006f * random.nextFloat();
        } else {
            radius = 0.0021f + 0.0006f * random.nextFloat();
        }

        boolean clustered = random.nextFloat() < 0.72f;
        float x;
        float y;
        if (clustered) {
            int cluster = random.nextInt(staticClusterX.length);
            x = staticClusterX[cluster] + (float) random.nextGaussian() * aspect * 0.055f;
            y = staticClusterY[cluster] + (float) random.nextGaussian() * 0.085f;
        } else {
            x = random.nextFloat() * aspect;
            y = random.nextFloat();
        }

        StaticBead bead = new StaticBead();
        bead.radius = radius;
        bead.mass = radius * radius * radius;
        bead.aspect = 0.85f + 0.40f * random.nextFloat();
        bead.x = clamp(x, radius + 0.003f, aspect - radius - 0.003f);
        bead.y = clamp(y, radius + 0.003f, 1f - radius - 0.003f);
        staticBeads.add(bead);
    }

    // ---------------------------------------------------------------- 渲染数据

    /**
     * 写入镜头水滴 GPU 状态：每个水滴两个 RGBA32F 纹理元素。
     * 第 0 行是 (x, y, radius, aspectY)，第 1 行是
     * (tail/slide, wobblePhase, wobbleAmount, lobeRadius)。
     */
    public int writeLensParticles(float[] out) {
        int count = 0;
        int row1 = LENS_CAPACITY * 4;
        for (LensDroplet drop : lensDrops) {
            if (!drop.alive || count >= LENS_CAPACITY) {
                continue;
            }
            float radius = renderRadius(drop.radius, drop.age, drop.life);
            if (radius < 0.00035f) {
                continue;
            }
            int base = count * 4;
            out[base] = drop.x;
            out[base + 1] = drop.y;
            out[base + 2] = radius;
            out[base + 3] = drop.aspect;
            out[row1 + base] = drop.sliding
                    ? clamp(drop.vy * 2.0f, 0f, 1f) : 0f;
            out[row1 + base + 1] = drop.wobblePhase;
            out[row1 + base + 2] = drop.wobbleAmount;
            out[row1 + base + 3] = drop.lobeRadius;
            count++;
        }
        return count;
    }

    /**
     * 写入玻璃水滴 GPU 状态；布局与镜头水滴一致。
     */
    public int writeGlassParticles(float[] out) {
        int count = 0;
        int row1 = GLASS_CAPACITY * 4;
        for (GlassDroplet drop : glassDrops) {
            if (!drop.alive || count >= GLASS_CAPACITY) {
                continue;
            }
            float radius = renderRadius(drop.radius, drop.age, drop.life);
            if (radius < 0.00035f) {
                continue;
            }
            int base = count * 4;
            out[base] = drop.x;
            out[base + 1] = drop.y;
            out[base + 2] = radius;
            out[base + 3] = drop.aspect;
            out[row1 + base] = drop.sliding
                    ? clamp(drop.vy * 2.2f, 0f, 1f) : 0f;
            out[row1 + base + 1] = drop.wobblePhase;
            out[row1 + base + 2] = drop.wobbleAmount;
            out[row1 + base + 3] = drop.lobeRadius;
            count++;
        }
        return count;
    }

    /** 静态装饰水珠只写一行 (x, y, radius, aspect)，由独立高度场缓存渲染。 */
    public int writeStaticParticles(float[] out) {
        int count = 0;
        for (StaticBead bead : staticBeads) {
            if (!bead.alive || count >= STATIC_CAPACITY) {
                continue;
            }
            int base = count * 4;
            out[base] = bead.x;
            out[base + 1] = bead.y;
            out[base + 2] = bead.radius;
            out[base + 3] = bead.aspect;
            count++;
        }
        return count;
    }

    public void fillWetness(float[] destination) {
        wetness.copyTo(destination);
    }

    public void fillMist(float[] destination) {
        mist.copyTo(destination);
    }

    private static float renderRadius(float radius, float age, float life) {
        float remaining = life - age;
        if (remaining >= 1.2f) {
            return radius;
        }
        float fade = Math.max(0f, Math.min(1f, remaining / 1.2f));
        fade = fade * fade * (3f - 2f * fade);
        return radius * fade;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}

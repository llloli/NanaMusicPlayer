package com.nana.musicplayer.client.weather.effect;

import com.nana.musicplayer.client.weather.WeatherEffect;
import com.nana.musicplayer.client.weather.WeatherEngine;
import com.nana.musicplayer.client.weather.render.WaterFilmRenderer;
import io.github.ssbaxys.lumina.neoforge.ShaderQuadCanvas;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextureRef;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 屏幕水痕效果。
 *
 * <p>雨滴落在窗口玻璃上后先黏成小水珠，随后部分水珠在重力作用下缓慢滑落，
 * 滑落时留下会逐渐变淡的湿润轨迹。滑落的大水珠会吸收经过的小水珠并变大，
 * 有时还会分叉出更小的滑落水珠。雨停后不再生成新水珠，水珠和轨迹随水痕通道
 * 慢慢衰减、蒸发。水痕直接绘制在窗口玻璃的前景层上，不使用普通 UI 容器的碰撞。</p>
 *
 * <p>水珠轮廓不是正圆：每颗水珠都会生成一条上窄下圆、左右不对称的水滴轮廓线，
 * 顶部用指数收束成尖顶，底部按圆润曲线闭合。滑落时形状不是固定贴图：重力拖拽会让
 * 水珠纵向拉长、横向收窄，表面张力和阻尼组成弹簧让形变回归；吸附、分叉会注入毛细波，
 * 使轮廓左右摆动、顶部倾斜。水珠主体在有折射着色器时采样当前帧，按轮廓法线折射背景、
 * 用菲涅耳叠加反射和高光，不再使用固定的灰色/蓝色色块；拖尾也使用同一帧，在
 * water_trail 着色器里按拟合出的左右边界折射/反射背景。没有着色器时回退到自研网格。</p>
 */
public final class WaterFilmEffect implements WeatherEffect {
    private static final int MAX_DROPS = 1000;
    private static final float SPAWN_PER_WIDTH = 0.024f;
    private static final float TRAIL_LIFETIME = 3.0f;
    private static final float TRAIL_INTERVAL = 0.09f;
    private static final float MAX_RADIUS = 4.0f;
    private static final float TAU = (float) (Math.PI * 2.0);
    private static final int SHAPE_ROWS = 10;

    private final Random random = new Random();
    private final List<Drop> drops = new ArrayList<>();
    private float accumulator;

    @Override
    public String id() {
        return "waterfilm";
    }

    @Override
    public void update(WeatherEngine engine, float dt) {
        if (dt <= 0f) {
            return;
        }
        float width = engine.width();
        float height = engine.height();
        if (width <= 1f || height <= 1f) {
            return;
        }
        float film = engine.channels().waterFilmWeight();
        if (film <= 0.001f) {
            drops.clear();
            accumulator = 0f;
            return;
        }

        // 用雨通道控制是否继续生成；水痕通道下降得很慢，所以雨停后不会再长出新水珠，
        // 但已有的水珠和轨迹仍会按水痕通道的权重慢慢变淡。
        float rain = engine.channels().rainAmount();
        if (rain > 0.0005f) {
            accumulator = Math.min(2f, accumulator
                    + width * SPAWN_PER_WIDTH * rain * dt);
            while (accumulator >= 1f && drops.size() < MAX_DROPS) {
                accumulator -= 1f;
                drops.add(spawnDrop(width, height));
            }
        } else {
            accumulator = 0f;
        }

        for (int i = drops.size() - 1; i >= 0; i--) {
            Drop drop = drops.get(i);
            drop.age += dt;
            for (TrailPoint point : drop.trail) {
                point.age += dt;
            }
            drop.trail.removeIf(point -> point.age >= TRAIL_LIFETIME);
            if (drop.age >= drop.life) {
                drops.remove(i);
                continue;
            }
            if (!drop.sliding) {
                updateShapePhysics(drop, dt);
                continue;
            }

            drop.slideDelay -= dt;
            if (drop.slideDelay > 0f) {
                updateShapePhysics(drop, dt);
                continue;
            }
            drop.speed = Math.min(drop.maxSpeed, drop.speed + drop.accel * dt);
            drop.y += drop.speed * dt;
            drop.radius = Math.min(MAX_RADIUS, drop.radius + 0.03f * dt);
            // 重力拖拽使水珠沿速度方向拉长、表面张力把它拉回；毛细波随时间摆动。
            updateShapePhysics(drop, dt);

            drop.trailTimer -= dt;
            if (drop.trailTimer <= 0f) {
                float trailHalf = drop.maxHalfWidth * drop.visualWidth * 0.75f;
                drop.trail.add(new TrailPoint(drop.currentX(), drop.y, trailHalf));
                drop.trailTimer = TRAIL_INTERVAL;
            }

            drop.branchTimer -= dt;
            if (drop.branchTimer <= 0f) {
                drop.branchTimer = 2f + random.nextFloat() * 3f;
                if (drops.size() < MAX_DROPS && random.nextFloat() < 0.55f) {
                    drops.add(spawnBranch(drop, width, height));
                    drop.shapeWobbleAmp = Math.min(0.20f, drop.shapeWobbleAmp + 0.012f);
                }
            }

            if (drop.y - drop.radius > height + 2f) {
                drops.remove(i);
            }
        }

        aggregate();
        if (film <= 0.002f) {
            drops.clear();
        }
    }

    @Override
    public void renderOverlay(Canvas canvas, WeatherEngine engine) {
        float film = engine.channels().waterFilmWeight();
        if (film <= 0.001f || drops.isEmpty()) {
            return;
        }

        // 光学版本：先抓一帧当前画面，再画折射拖尾和水珠；不可用时回退到 Canvas 网格。
        if (drawOptical(canvas, film)) {
            return;
        }
        for (Drop drop : drops) {
            drawTrail(canvas, drop, film);
        }
        for (Drop drop : drops) {
            drawDrop(canvas, drop, film);
        }
    }

    /**
     * 抓取一帧当前画面，让拖尾和水珠在着色器里折射背景、叠反射和高光。
     * 返回 false 表示当前后端没有折射能力，调用方继续使用 Canvas 网格版本。
     */
    private boolean drawOptical(Canvas canvas, float film) {
        if (!(canvas instanceof ShaderQuadCanvas target) || !WaterFilmRenderer.available()) {
            return false;
        }
        TextureRef frame = target.captureEffectFrame();
        if (frame == null) {
            return false;
        }
        List<WaterFilmRenderer.OpticalTrail> trails = new ArrayList<>();
        List<WaterFilmRenderer.OpticalDrop> optical = new ArrayList<>(drops.size());
        for (Drop drop : drops) {
            float alpha = dropFade(drop) * film;
            if (alpha <= 0.002f) {
                continue;
            }
            WaterFilmRenderer.OpticalTrail trail = buildOpticalTrail(drop, film);
            if (trail != null) {
                trails.add(trail);
            }
            optical.add(new WaterFilmRenderer.OpticalDrop(
                    drop.currentX(), drop.y, drop.visualWidth, drop.visualHeight,
                    drop.topExponent, drop.bottomExponent, drop.topFactor,
                    drop.centerAmplitude, drop.centerAmplitude2,
                    drop.irregularPhase, drop.irregularPhase2,
                    drop.centerPhase, drop.centerPhase2,
                    drop.shapeWobbleAmp, drop.shapeWobblePhase, drop.lean, alpha));
        }
        WaterFilmRenderer.renderTrails(target, frame, trails);
        return WaterFilmRenderer.renderDrops(target, frame, optical);
    }

    private Drop spawnDrop(float width, float height) {
        Drop drop = new Drop();
        drop.baseX = random.nextFloat() * width;
        drop.y = random.nextFloat() * height;
        drop.alpha = 0.50f + random.nextFloat() * 0.35f;
        boolean sliding = random.nextFloat() < 0.34f;
        if (sliding) {
            drop.sliding = true;
            drop.radius = 1.2f + random.nextFloat() * 1.6f;
            drop.slideDelay = 0.35f + random.nextFloat() * 2.2f;
            drop.maxSpeed = 18f + random.nextFloat() * 42f;
            drop.accel = 5f + random.nextFloat() * 15f;
            drop.wobbleAmp = 0.35f + random.nextFloat() * 1.4f;
            drop.wobbleFreq = 0.9f + random.nextFloat() * 1.8f;
            drop.wobblePhase = random.nextFloat() * TAU;
            drop.branchTimer = 2f + random.nextFloat() * 3f;
            drop.life = 22f + random.nextFloat() * 10f;
        } else {
            drop.radius = 0.6f + random.nextFloat() * 1.3f;
            drop.life = 5.5f + random.nextFloat() * 5.5f;
        }
        shapeDrop(drop);
        return drop;
    }

    private Drop spawnBranch(Drop parent, float width, float height) {
        Drop branch = new Drop();
        float side = random.nextBoolean() ? 1f : -1f;
        branch.baseX = Math.max(0f, Math.min(width,
                parent.currentX() + side * (parent.radius * 1.6f + random.nextFloat() * 4f)));
        branch.y = Math.min(height, parent.y + parent.radius * (0.2f + random.nextFloat() * 0.5f));
        branch.radius = Math.max(0.5f, parent.radius * (0.45f + random.nextFloat() * 0.2f));
        branch.alpha = parent.alpha;
        branch.sliding = true;
        branch.slideDelay = 0.15f + random.nextFloat() * 0.65f;
        branch.speed = parent.speed * 0.55f;
        branch.maxSpeed = parent.maxSpeed * 0.75f;
        branch.accel = parent.accel * 0.8f;
        branch.wobbleAmp = 0.25f + random.nextFloat() * 1.0f;
        branch.wobbleFreq = 1.0f + random.nextFloat() * 1.8f;
        branch.wobblePhase = random.nextFloat() * TAU;
        branch.branchTimer = 3f + random.nextFloat() * 3f;
        branch.life = 18f + random.nextFloat() * 10f;
        shapeDrop(branch);
        // 分叉出来的小水珠继承母水珠的一部分形变，不会突然变成完全静止的新预设。
        branch.stretch = Math.max(0.90f, parent.stretch);
        branch.stretchVelocity = parent.stretchVelocity * 0.5f;
        branch.shapeWobbleAmp = Math.min(0.20f, parent.shapeWobbleAmp + 0.02f);
        branch.shapeWobblePhase = parent.shapeWobblePhase;
        branch.lean = parent.lean * 0.5f;
        updateVisualSize(branch);
        rebuildShape(branch);
        return branch;
    }

    /**
     * 给每颗水珠生成基础水滴参数：顶部/底部收束指数、顶部收窄比例和毛细扰动相位。
     * 之后的轮廓每帧根据拉伸、毛细波和倾斜重新计算，不再是一张固定形状的贴图。
     */
    private void shapeDrop(Drop drop) {
        if (drop.sliding) {
            drop.widthRatio = 1.38f + random.nextFloat() * 0.18f;
            drop.heightRatio = 1.90f + random.nextFloat() * 0.35f;
            drop.topExponent = 0.98f + random.nextFloat() * 0.24f;
            drop.topFactor = 0.60f + random.nextFloat() * 0.18f;
        } else {
            drop.widthRatio = 1.34f + random.nextFloat() * 0.32f;
            drop.heightRatio = 1.42f + random.nextFloat() * 0.34f;
            drop.topExponent = 0.70f + random.nextFloat() * 0.30f;
            drop.topFactor = 0.68f + random.nextFloat() * 0.18f;
        }
        drop.bottomExponent = 0.36f + random.nextFloat() * 0.24f;
        drop.irregularPhase = random.nextFloat() * TAU;
        drop.irregularPhase2 = random.nextFloat() * TAU;
        drop.centerAmplitude = (drop.sliding ? 0.055f : 0.04f)
                + random.nextFloat() * 0.04f;
        drop.centerAmplitude2 = drop.centerAmplitude * (0.25f + random.nextFloat() * 0.25f);
        drop.centerPhase = random.nextFloat() * TAU;
        drop.centerPhase2 = random.nextFloat() * TAU;
        drop.stretch = 1f;
        drop.stretchVelocity = 0f;
        drop.shapeWobbleAmp = 0.02f + random.nextFloat() * 0.025f;
        drop.shapeWobblePhase = random.nextFloat() * TAU;
        drop.lean = 0f;
        updateVisualSize(drop);
        rebuildShape(drop);

        drop.glintU = drop.sliding
                ? 0.20f + random.nextFloat() * 0.10f
                : 0.24f + random.nextFloat() * 0.14f;
        drop.glintX = -0.70f + random.nextFloat() * 0.25f;
        drop.glintWidthRatio = 0.38f + random.nextFloat() * 0.22f;
        drop.glintHeightRatio = 0.14f + random.nextFloat() * 0.08f;
        drop.glint2U = drop.sliding
                ? 0.32f + random.nextFloat() * 0.10f
                : 0.38f + random.nextFloat() * 0.12f;
        drop.glint2X = 0.15f + random.nextFloat() * 0.25f;
        drop.glint2WidthRatio = 0.16f + random.nextFloat() * 0.10f;
        drop.glint2HeightRatio = 0.07f + random.nextFloat() * 0.06f;
    }

    /**
     * 每帧按当前物理状态重建轮廓：重力拖拽产生的纵向拉伸用弹簧-阻尼回归，
     * 吸附/分叉注入的毛细波让两侧边界摆动，顶部随波形略微倾斜。
     */
    private static void updateShapePhysics(Drop drop, float dt) {
        float drag = drop.sliding && drop.slideDelay <= 0f
                ? Math.min(1f, Math.max(0f, drop.speed / 55f))
                : 0f;
        float targetStretch = 1f + 0.24f * drag;
        drop.stretchVelocity += (targetStretch - drop.stretch) * 18f * dt;
        drop.stretchVelocity *= Math.max(0f, 1f - 7.5f * dt);
        drop.stretch = Math.max(0.82f, Math.min(1.38f,
                drop.stretch + drop.stretchVelocity * dt));
        updateVisualSize(drop);

        drop.shapeWobblePhase += (5.5f + 5.5f * drag
                + 1.5f / Math.max(1f, drop.radius)) * dt;
        float targetWobble = 0.018f + 0.07f * drag;
        drop.shapeWobbleAmp += (targetWobble - drop.shapeWobbleAmp)
                * Math.min(1f, 2.4f * dt);
        float targetLean = drop.shapeWobbleAmp
                * (float) Math.sin(drop.shapeWobblePhase + 0.9f) * 0.7f;
        drop.lean += (targetLean - drop.lean) * Math.min(1f, 6f * dt);
        rebuildShape(drop);
    }

    private static void updateVisualSize(Drop drop) {
        float stretch = Math.max(0.5f, drop.stretch);
        float root = (float) Math.sqrt(stretch);
        drop.visualWidth = Math.max(0.1f, drop.radius * drop.widthRatio / root);
        drop.visualHeight = Math.max(0.1f, drop.radius * drop.heightRatio * root);
    }

    /** 由基础参数和当前动态形变重新生成 10 行轮廓；网格回退和着色器共用同一套轮廓。 */
    private static void rebuildShape(Drop drop) {
        float maxHalf = 0f;
        for (int i = 0; i <= SHAPE_ROWS; i++) {
            float u = i / (float) SHAPE_ROWS;
            float sine = (float) Math.sin(Math.PI * u);
            float exponent = drop.topExponent + (drop.bottomExponent - drop.topExponent) * u;
            float shape = (float) Math.pow(Math.max(0f, sine), exponent);
            float factor = drop.topFactor + (1f - drop.topFactor) * u;
            float noise = 1f
                    + 0.08f * (float) Math.sin(u * 5.7f + drop.irregularPhase)
                    + 0.04f * (float) Math.sin(u * 9.3f + drop.irregularPhase2);
            float wave = 1f + drop.shapeWobbleAmp
                    * (float) Math.sin(u * 6.2831853f * 1.6f + drop.shapeWobblePhase);
            drop.shapeHalfWidth[i] = Math.max(0f, 0.5f * shape * factor * noise * wave);
            drop.shapeCenter[i] = drop.centerAmplitude
                    * (float) Math.sin(u * 3.4f + drop.centerPhase)
                    + drop.centerAmplitude2
                    * (float) Math.sin(u * 6.8f + drop.centerPhase2)
                    + drop.lean * (1f - u);
            maxHalf = Math.max(maxHalf, drop.shapeHalfWidth[i]);
        }
        drop.maxHalfWidth = maxHalf;
    }

    private static float shapeHalfAt(Drop drop, float u) {
        float position = Math.max(0f, Math.min(1f, u)) * SHAPE_ROWS;
        int index = Math.min(SHAPE_ROWS - 1, (int) position);
        float t = position - index;
        return drop.shapeHalfWidth[index]
                + (drop.shapeHalfWidth[index + 1] - drop.shapeHalfWidth[index]) * t;
    }

    private static float shapeCenterAt(Drop drop, float u) {
        float position = Math.max(0f, Math.min(1f, u)) * SHAPE_ROWS;
        int index = Math.min(SHAPE_ROWS - 1, (int) position);
        float t = position - index;
        return drop.shapeCenter[index]
                + (drop.shapeCenter[index + 1] - drop.shapeCenter[index]) * t;
    }

    /**
     * 滑落的大水珠吞并经过的静止小水珠。被吞并的小水珠消失，大水珠略微变胖。
     */
    private void aggregate() {
        for (int i = drops.size() - 1; i >= 0; i--) {
            Drop slider = drops.get(i);
            if (!slider.sliding) {
                continue;
            }
            float sx = slider.currentX();
            for (int j = drops.size() - 1; j >= 0; j--) {
                if (i == j) {
                    continue;
                }
                Drop other = drops.get(j);
                if (other.sliding) {
                    continue;
                }
                float dx = sx - other.baseX;
                float dy = slider.y - other.y;
                float radius = slider.radius + other.radius * 0.8f;
                if (dx * dx + dy * dy > radius * radius) {
                    continue;
                }
                slider.radius = Math.min(MAX_RADIUS, slider.radius + other.radius * 0.35f);
                slider.alpha = Math.min(1f, slider.alpha + 0.04f);
                // 吞并小水珠时把一部分表面能转成毛细波和拉伸振荡。
                slider.shapeWobbleAmp = Math.min(0.20f,
                        slider.shapeWobbleAmp + other.radius * 0.025f);
                slider.stretchVelocity += other.radius * 0.25f;
                slider.lean += (random.nextFloat() - 0.5f) * other.radius * 0.06f;
                drops.remove(j);
                if (j < i) {
                    i--;
                }
            }
        }
    }

    private static float dropFade(Drop drop) {
        float fadeIn = Math.min(1f, drop.age / 0.35f);
        float fadeOut = Math.min(1f, (drop.life - drop.age) / 1.2f);
        return drop.alpha * Math.max(0f, Math.min(fadeIn, fadeOut));
    }

    private static void drawTrail(Canvas canvas, Drop drop, float film) {
        if (drop.trail.size() < 2) {
            return;
        }
        float baseAlpha = dropFade(drop) * film;
        if (baseAlpha <= 0.002f) {
            return;
        }
        // 外层是浅蓝色的透明水带，内层更窄、更亮一点；两层都按轨迹点记录的水珠宽度绘制，
        // 不再使用固定线宽，也不再叠加深灰色描边。
        drawTrailRibbon(canvas, drop, baseAlpha, 1f, 0xFFC4E6FF, 0.16f);
        drawTrailRibbon(canvas, drop, baseAlpha, 0.45f, 0xFFFFFFFF, 0.20f);
    }

    private static void drawTrailRibbon(Canvas canvas, Drop drop, float baseAlpha,
                                        float widthScale, int color, float alphaScale) {
        for (int i = 1; i < drop.trail.size(); i++) {
            TrailPoint older = drop.trail.get(i - 1);
            TrailPoint newer = drop.trail.get(i);
            float olderFade = Math.max(0f, 1f - older.age / TRAIL_LIFETIME);
            float newerFade = Math.max(0f, 1f - newer.age / TRAIL_LIFETIME);
            float olderAlpha = baseAlpha * olderFade * alphaScale;
            float newerAlpha = baseAlpha * newerFade * alphaScale;
            if (olderAlpha <= 0.005f && newerAlpha <= 0.005f) {
                continue;
            }
            // 靠近水珠头部的轨迹最宽，越往上方旧轨迹越窄，宽度来自水珠自身宽度。
            float olderWidth = older.halfWidth * widthScale
                    * (0.40f + 0.60f * olderFade);
            float newerWidth = newer.halfWidth * widthScale
                    * (0.40f + 0.60f * newerFade);
            int olderColor = Color.withAlpha(color, olderAlpha);
            int newerColor = Color.withAlpha(color, newerAlpha);
            canvas.fillQuad(older.x - olderWidth, older.y,
                    newer.x - newerWidth, newer.y,
                    newer.x + newerWidth, newer.y,
                    older.x + olderWidth, older.y,
                    olderColor, newerColor, newerColor, olderColor);
        }
    }

    /**
     * 把一条拖尾转成折射着色器需要的包围盒和左右边界曲线。
     * 边界按轨迹中实际记录的宽度、每个轨迹点的年龄衰减和当前路径拟合出来，
     * 因此拖尾的宽度会跟着水珠尺寸、位置和物理轨迹一起变化。
     */
    private static WaterFilmRenderer.OpticalTrail buildOpticalTrail(Drop drop, float film) {
        List<TrailPoint> trail = drop.trail;
        if (trail.size() < 2) {
            return null;
        }
        float baseAlpha = dropFade(drop) * film;
        if (baseAlpha <= 0.002f) {
            return null;
        }
        float yMin = Float.POSITIVE_INFINITY;
        float yMax = Float.NEGATIVE_INFINITY;
        float xMin = Float.POSITIVE_INFINITY;
        float xMax = Float.NEGATIVE_INFINITY;
        for (TrailPoint point : trail) {
            float fade = Math.max(0f, 1f - point.age / TRAIL_LIFETIME);
            float half = point.halfWidth * (0.40f + 0.60f * fade);
            yMin = Math.min(yMin, point.y);
            yMax = Math.max(yMax, point.y);
            xMin = Math.min(xMin, point.x - half);
            xMax = Math.max(xMax, point.x + half);
        }
        float margin = 1.0f;
        xMin -= margin;
        xMax += margin;
        yMin -= margin;
        yMax += margin;
        float width = xMax - xMin;
        float height = yMax - yMin;
        if (width < 0.6f || height < 0.6f) {
            return null;
        }
        float centerX = (xMin + xMax) * 0.5f;
        float centerY = (yMin + yMax) * 0.5f;
        float halfWidth = width * 0.5f;
        float[] left = fitTrailBoundary(trail, centerX, halfWidth, yMin, height, true);
        float[] right = fitTrailBoundary(trail, centerX, halfWidth, yMin, height, false);
        float topFade = Math.max(0f, 1f - trail.get(0).age / TRAIL_LIFETIME);
        float bottomFade = Math.max(0f, 1f - trail.get(trail.size() - 1).age / TRAIL_LIFETIME);
        return new WaterFilmRenderer.OpticalTrail(centerX, centerY, width, height,
                left[0], left[1], left[2], right[0], right[1], right[2],
                baseAlpha * topFade, baseAlpha * bottomFade);
    }

    /**
     * 对拖尾的一条边界做最小二乘二次拟合，返回 [a,b,c]，使 x(u) = a + b*u + c*u²。
     * 点不够或矩阵退化时退回直线拟合，避免拖尾抖动。
     */
    private static float[] fitTrailBoundary(List<TrailPoint> trail, float centerX, float halfWidth,
                                           float yMin, float height, boolean leftSide) {
        double s0 = 0.0;
        double s1 = 0.0;
        double s2 = 0.0;
        double s3 = 0.0;
        double s4 = 0.0;
        double t0 = 0.0;
        double t1 = 0.0;
        double t2 = 0.0;
        int count = 0;
        for (TrailPoint point : trail) {
            float fade = Math.max(0f, 1f - point.age / TRAIL_LIFETIME);
            float half = point.halfWidth * (0.40f + 0.60f * fade);
            double u = (point.y - yMin) / height;
            double value = (point.x + (leftSide ? -half : half) - centerX) / halfWidth;
            double u2 = u * u;
            s0 += 1.0;
            s1 += u;
            s2 += u2;
            s3 += u2 * u;
            s4 += u2 * u2;
            t0 += value;
            t1 += value * u;
            t2 += value * u2;
            count++;
        }
        if (count < 2) {
            return new float[]{0f, 0f, 0f};
        }
        if (count >= 3) {
            double det = s0 * (s2 * s4 - s3 * s3)
                    - s1 * (s1 * s4 - s3 * s2)
                    + s2 * (s1 * s3 - s2 * s2);
            if (Math.abs(det) > 1.0e-9) {
                double a = (t0 * (s2 * s4 - s3 * s3)
                        - s1 * (t1 * s4 - s3 * t2)
                        + s2 * (t1 * s3 - s2 * t2)) / det;
                double b = (s0 * (t1 * s4 - s3 * t2)
                        - t0 * (s1 * s4 - s3 * s2)
                        + s2 * (s1 * t2 - t1 * s2)) / det;
                double c = (s0 * (s2 * t2 - t1 * s3)
                        - s1 * (s1 * t2 - t1 * s2)
                        + t0 * (s1 * s3 - s2 * s2)) / det;
                return new float[]{(float) a, (float) b, (float) c};
            }
        }
        double det = s0 * s2 - s1 * s1;
        if (Math.abs(det) > 1.0e-9) {
            double a = (t0 * s2 - s1 * t1) / det;
            double b = (s0 * t1 - s1 * t0) / det;
            return new float[]{(float) a, (float) b, 0f};
        }
        return new float[]{(float) (s0 == 0.0 ? 0.0 : t0 / s0), 0f, 0f};
    }

    private static void drawDrop(Canvas canvas, Drop drop, float film) {
        float alpha = dropFade(drop) * film;
        if (alpha <= 0.002f) {
            return;
        }
        float x = drop.currentX();
        float y = drop.y;
        float radius = drop.radius;
        float w = drop.visualWidth;
        float h = drop.visualHeight;

        // 向右下偏移的浅蓝色暗影，保持透明感，不用深灰。
        int shadow = Color.withAlpha(0xFF5F88AA, alpha * 0.10f);
        drawMesh(canvas, drop, x + radius * 0.24f, y + radius * 0.34f,
                w, h, shadow, shadow);

        // 水滴主体：偏青的浅色透明渐变，顶部白亮、底部淡蓝，减少灰色感。
        int bodyTop = Color.withAlpha(0xFFE3F6FF, alpha * 0.38f);
        int bodyBottom = Color.withAlpha(0xFFB3DBF5, alpha * 0.15f);
        drawMesh(canvas, drop, x, y, w, h, bodyTop, bodyBottom);

        drawOutline(canvas, drop, x, y, w, h, radius, alpha);
        drawTopRim(canvas, drop, x, y, w, h, radius, alpha);

        // 左上方细长主高光，右侧再补一块更小的次高光。
        drawGlint(canvas, drop, x, y, w, h, drop.glintU, drop.glintX,
                drop.glintWidthRatio, drop.glintHeightRatio, alpha, 0.82f);
        drawGlint(canvas, drop, x, y, w, h, drop.glint2U, drop.glint2X,
                drop.glint2WidthRatio, drop.glint2HeightRatio, alpha, 0.36f);
    }

    /** 按水珠轮廓逐行铺四边形；每一行的左右边界由 shapeHalfWidth/shapeCenter 决定。 */
    private static void drawMesh(Canvas canvas, Drop drop, float x, float y,
                                 float w, float h, int topColor, int bottomColor) {
        float top = y - h * 0.5f;
        for (int i = 0; i < SHAPE_ROWS; i++) {
            float u0 = i / (float) SHAPE_ROWS;
            float u1 = (i + 1) / (float) SHAPE_ROWS;
            float y0 = top + h * u0;
            float y1 = top + h * u1;
            float l0 = x + w * (drop.shapeCenter[i] - drop.shapeHalfWidth[i]);
            float r0 = x + w * (drop.shapeCenter[i] + drop.shapeHalfWidth[i]);
            float l1 = x + w * (drop.shapeCenter[i + 1] - drop.shapeHalfWidth[i + 1]);
            float r1 = x + w * (drop.shapeCenter[i + 1] + drop.shapeHalfWidth[i + 1]);
            if (r0 - l0 <= 0.0001f && r1 - l1 <= 0.0001f) {
                continue;
            }
            int color0 = Color.lerp(topColor, bottomColor, u0);
            int color1 = Color.lerp(topColor, bottomColor, u1);
            canvas.fillQuad(l0, y0, l1, y1, r1, y1, r0, y0,
                    color0, color1, color1, color0);
        }
    }

    private static void drawOutline(Canvas canvas, Drop drop, float x, float y,
                                    float w, float h, float radius, float alpha) {
        float top = y - h * 0.5f;
        float width = Math.max(0.35f, radius * 0.09f);
        int outline = Color.withAlpha(0xFF74ACD1, alpha * 0.28f);
        for (int i = 0; i < SHAPE_ROWS; i++) {
            float u0 = i / (float) SHAPE_ROWS;
            float u1 = (i + 1) / (float) SHAPE_ROWS;
            float y0 = top + h * u0;
            float y1 = top + h * u1;
            float l0 = x + w * (drop.shapeCenter[i] - drop.shapeHalfWidth[i]);
            float r0 = x + w * (drop.shapeCenter[i] + drop.shapeHalfWidth[i]);
            float l1 = x + w * (drop.shapeCenter[i + 1] - drop.shapeHalfWidth[i + 1]);
            float r1 = x + w * (drop.shapeCenter[i + 1] + drop.shapeHalfWidth[i + 1]);
            canvas.drawLine(l0, y0, l1, y1, width, outline);
            canvas.drawLine(r0, y0, r1, y1, width, outline);
        }
    }

    /** 顶部圆润一侧沿轮廓叠加冷白反射线；其余轮廓保持深色，增强水珠的通透感。 */
    private static void drawTopRim(Canvas canvas, Drop drop, float x, float y,
                                   float w, float h, float radius, float alpha) {
        float top = y - h * 0.5f;
        int rim = Color.withAlpha(0xFFFFFFFF, alpha * 0.38f);
        float width = Math.max(0.3f, radius * 0.055f);
        int rows = Math.max(1, SHAPE_ROWS / 3);
        for (int i = 0; i < rows; i++) {
            float u0 = i / (float) SHAPE_ROWS;
            float u1 = (i + 1) / (float) SHAPE_ROWS;
            float y0 = top + h * u0;
            float y1 = top + h * u1;
            float l0 = x + w * (drop.shapeCenter[i] - drop.shapeHalfWidth[i]);
            float r0 = x + w * (drop.shapeCenter[i] + drop.shapeHalfWidth[i]);
            float l1 = x + w * (drop.shapeCenter[i + 1] - drop.shapeHalfWidth[i + 1]);
            float r1 = x + w * (drop.shapeCenter[i + 1] + drop.shapeHalfWidth[i + 1]);
            canvas.drawLine(l0, y0, l1, y1, width, rim);
            canvas.drawLine(r0, y0, r1, y1, width, rim);
        }
    }

    private static void drawGlint(Canvas canvas, Drop drop, float x, float y,
                                  float w, float h, float u, float xFactor,
                                  float widthRatio, float heightRatio,
                                  float alpha, float strength) {
        float half = w * shapeHalfAt(drop, u);
        if (half <= 0.02f) {
            return;
        }
        float glintW = half * widthRatio;
        float glintH = h * heightRatio;
        if (glintW <= 0.08f || glintH <= 0.08f) {
            return;
        }
        float center = x + w * shapeCenterAt(drop, u);
        float left = center + half * xFactor;
        float top = y - h * 0.5f + h * u;
        canvas.fillRoundRect(left, top, glintW, glintH,
                new Radii(glintW * 0.45f, glintW * 0.45f,
                        glintW * 0.28f, glintW * 0.28f),
                Brush.vertical(Color.withAlpha(0xFFFFFFFF, alpha * strength),
                        Color.withAlpha(0xFFFFFFFF, alpha * strength * 0.15f)));
    }

    private static final class Drop {
        private float baseX;
        private float y;
        private float radius;
        private float widthRatio;
        private float heightRatio;
        private float topExponent;
        private float bottomExponent;
        private float topFactor;
        private float centerAmplitude;
        private float centerAmplitude2;
        private float irregularPhase;
        private float irregularPhase2;
        private float centerPhase;
        private float centerPhase2;
        private float shapeWobbleAmp;
        private float shapeWobblePhase;
        private float lean;
        private float stretch = 1f;
        private float stretchVelocity;
        private float visualWidth;
        private float visualHeight;
        private final float[] shapeHalfWidth = new float[SHAPE_ROWS + 1];
        private final float[] shapeCenter = new float[SHAPE_ROWS + 1];
        private float maxHalfWidth;
        private float glintU;
        private float glintX;
        private float glintWidthRatio;
        private float glintHeightRatio;
        private float glint2U;
        private float glint2X;
        private float glint2WidthRatio;
        private float glint2HeightRatio;
        private float alpha;
        private float age;
        private float life;
        private boolean sliding;
        private float slideDelay;
        private float speed;
        private float maxSpeed;
        private float accel;
        private float wobbleAmp;
        private float wobbleFreq;
        private float wobblePhase;
        private float trailTimer;
        private float branchTimer;
        private final List<TrailPoint> trail = new ArrayList<>();

        private float currentX() {
            if (!sliding || wobbleAmp <= 0f) {
                return baseX;
            }
            return baseX + (float) Math.sin(age * wobbleFreq + wobblePhase) * wobbleAmp;
        }
    }

    private static final class TrailPoint {
        private final float x;
        private final float y;
        private final float halfWidth;
        private float age;

        private TrailPoint(float x, float y, float halfWidth) {
            this.x = x;
            this.y = y;
            this.halfWidth = halfWidth;
        }
    }
}

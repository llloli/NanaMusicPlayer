package com.nana.musicplayer.client.weather.effect;

import com.nana.musicplayer.client.weather.WeatherEffect;
import com.nana.musicplayer.client.weather.WeatherEngine;
import io.github.ssbaxys.lumina.render.Canvas;
import io.github.ssbaxys.lumina.render.Color;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 落雷效果。
 *
 * <p>雷通道与降水完全独立，因此可以只在阴云下打雷，也可以雨雷、雪雷组合。每次落雷会
 * 生成一条分叉的主闪电和短暂闪光；落雷间隔在 10 秒到 60 秒之间随机，强弱也随机。
 * 闪电绘制在场景层，位于云层之上、主界面之下；云层着色器读取同一闪光强度，让立体云在
 * 落雷时被照亮。</p>
 */
public final class LightningEffect implements WeatherEffect {
    private static final float MIN_INTERVAL = 10f;
    private static final float MAX_INTERVAL = 60f;

    private final Random random = new Random();
    private final List<Bolt> bolts = new ArrayList<>();
    private float flash;
    private boolean wasActive;
    private float nextStrike = MIN_INTERVAL + random.nextFloat() * (MAX_INTERVAL - MIN_INTERVAL);

    @Override
    public String id() {
        return "lightning";
    }

    /** 当前闪光强度（0..1）；供云层着色器使用。 */
    public float flash() {
        return flash;
    }

    /** 当前是否还有闪电或余辉需要绘制。 */
    public boolean active() {
        return flash > 0.001f || !bolts.isEmpty();
    }

    @Override
    public void update(WeatherEngine engine, float dt) {
        if (dt <= 0f) {
            return;
        }
        flash *= (float) Math.exp(-dt / 0.16f);
        if (flash < 0.002f) {
            flash = 0f;
        }
        for (Bolt bolt : bolts) {
            bolt.age += dt;
        }
        bolts.removeIf(bolt -> bolt.age >= bolt.life);

        float weight = engine.channels().lightningWeight();
        boolean active = weight > 0.001f;
        if (active && !wasActive) {
            // 雷通道刚激活时先尽快给一次反馈，之后的相邻落雷才严格按 10~60 秒随机。
            nextStrike = Math.min(nextStrike, 0.8f + random.nextFloat() * 1.7f);
        }
        wasActive = active;
        if (!active || engine.width() <= 1f || engine.height() <= 1f) {
            return;
        }
        // 相邻落雷按真实时间计时，间隔落在 10~60 秒。
        nextStrike -= dt;
        if (nextStrike <= 0f) {
            strike(engine.width(), engine.height());
        }
    }

    private void strike(float width, float height) {
        float strength = 0.35f + random.nextFloat() * 0.65f;
        flash = strength;
        nextStrike = MIN_INTERVAL + random.nextFloat() * (MAX_INTERVAL - MIN_INTERVAL);

        int segments = 12 + random.nextInt(5) + Math.round(strength * 3f);
        float startX = width * (0.18f + random.nextFloat() * 0.64f);
        float endY = height * (0.86f + random.nextFloat() * 0.16f);
        float drift = (random.nextFloat() - 0.5f) * width * 0.14f;
        float[][] main = new float[segments + 1][2];
        for (int i = 0; i <= segments; i++) {
            float t = i / (float) segments;
            float x = startX + drift * t;
            if (i > 0 && i < segments) {
                x += (random.nextFloat() - 0.5f) * width * 0.055f;
            }
            x = Math.max(4f, Math.min(width - 4f, x));
            main[i][0] = x;
            main[i][1] = -6f + (endY + 6f) * t;
        }

        List<float[][]> branches = new ArrayList<>();
        int branchCount = 2 + random.nextInt(3) + Math.round(strength * 2f);
        for (int b = 0; b < branchCount; b++) {
            int anchor = 2 + random.nextInt(Math.max(1, segments - 4));
            float bx = main[anchor][0];
            float by = main[anchor][1];
            float direction = random.nextBoolean() ? 1f : -1f;
            int length = 3 + random.nextInt(3);
            float[][] path = new float[length + 1][2];
            path[0][0] = bx;
            path[0][1] = by;
            for (int i = 1; i <= length; i++) {
                bx += direction * width * (0.015f + random.nextFloat() * 0.03f);
                by += height * (0.018f + random.nextFloat() * 0.035f);
                bx = Math.max(2f, Math.min(width - 2f, bx));
                path[i][0] = bx;
                path[i][1] = by;
            }
            branches.add(path);
        }
        bolts.add(new Bolt(main, branches, 0.16f + random.nextFloat() * 0.12f, strength));
    }

    @Override
    public void renderScene(Canvas canvas, WeatherEngine engine) {
        if (!active()) {
            return;
        }
        if (flash > 0.001f) {
            // 场景层的环境闪光仍在主界面之下；闪电线被面板挡住时也能看到雷光。
            canvas.fillRect(0f, 0f, engine.width(), engine.height(),
                    Color.withAlpha(0xFFDAE8FF, 0.10f * flash));
        }
        for (Bolt bolt : bolts) {
            float life = Math.max(0f, 1f - bolt.age / bolt.life);
            float strength = 0.45f + 0.55f * bolt.strength;
            float intensity = life * strength;
            if (intensity <= 0.01f) {
                continue;
            }
            float widthScale = 0.70f + 0.55f * bolt.strength;
            for (float[][] branch : bolt.branches) {
                drawPath(canvas, branch, 0.65f * widthScale, intensity * 0.7f);
            }
            drawPath(canvas, bolt.main, widthScale, intensity);
        }
    }

    private static void drawPath(Canvas canvas, float[][] path, float widthScale, float intensity) {
        int glow = Color.withAlpha(0xFF9FC4FF, 0.16f * intensity);
        int mid = Color.withAlpha(0xFFC9E0FF, 0.42f * intensity);
        int core = Color.withAlpha(0xFFF6FBFF, 0.98f * intensity);
        drawPass(canvas, path, 4.0f * widthScale, glow);
        drawPass(canvas, path, 2.0f * widthScale, mid);
        drawPass(canvas, path, 0.9f * widthScale, core);
    }

    private static void drawPass(Canvas canvas, float[][] path, float width, int color) {
        for (int i = 1; i < path.length; i++) {
            canvas.drawLine(path[i - 1][0], path[i - 1][1],
                    path[i][0], path[i][1], width, color);
        }
    }

    private static final class Bolt {
        private final float[][] main;
        private final List<float[][]> branches;
        private final float life;
        private final float strength;
        private float age;

        private Bolt(float[][] main, List<float[][]> branches, float life, float strength) {
            this.main = main;
            this.branches = branches;
            this.life = Math.max(0.05f, life);
            this.strength = strength;
        }
    }
}

package io.github.ssbaxys.lumina;

import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.Shadow;
import io.github.ssbaxys.lumina.render.ShapePaint;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 外阴影裁切：挖空的是元素本身的圆角轮廓，而不是扩张后的阴影形状。 */
class OuterShadowTest {

    static final class CutoutCanvas extends TestSupport.RecordingCanvas {
        boolean active;
        float centerX;
        float centerY;
        float halfWidth;
        float halfHeight;
        float topLeft;

        @Override
        protected void drawShape(float x0, float y0, float x1, float y1,
                                 float rTL, float rTR, float rBR, float rBL,
                                 int tl, int tr, int br, int bl, float stroke, float softness, ShapePaint paint) {
            ShadowCutout cut = shadowCutout();
            active = cut != null;
            if (cut != null) {
                centerX = cut.centerX();
                centerY = cut.centerY();
                halfWidth = cut.halfWidth();
                halfHeight = cut.halfHeight();
                topLeft = cut.topLeft();
            }
            super.drawShape(x0, y0, x1, y1, rTL, rTR, rBR, rBL, tl, tr, br, bl, stroke, softness, paint);
        }
    }

    @Test
    void outerShadowPassesElementOutlineAsCutout() {
        CutoutCanvas c = new CutoutCanvas();
        c.begin(400f, 300f);
        c.drawOuterShadow(50f, 40f, 100f, 40f, Radii.all(8f), new Shadow(4f, -6f, 5f, 2f, 0x80000000));
        c.end();
        assertTrue(c.active);
        assertEquals(-4f, c.centerX, 0.001f);
        assertEquals(6f, c.centerY, 0.001f);
        assertEquals(50f, c.halfWidth, 0.001f);
        assertEquals(20f, c.halfHeight, 0.001f);
        assertEquals(8f, c.topLeft, 0.001f);
    }

    @Test
    void outerShadowCutoutFollowsCanvasScale() {
        CutoutCanvas c = new CutoutCanvas();
        c.begin(800f, 600f);
        c.scale(2f, 2f);
        c.drawOuterShadow(50f, 40f, 100f, 40f, Radii.all(8f), new Shadow(4f, -6f, 5f, 2f, 0x80000000));
        c.end();
        assertTrue(c.active);
        assertEquals(-8f, c.centerX, 0.001f);
        assertEquals(12f, c.centerY, 0.001f);
        assertEquals(100f, c.halfWidth, 0.001f);
        assertEquals(40f, c.halfHeight, 0.001f);
        assertEquals(16f, c.topLeft, 0.001f);
    }

    @Test
    void cutoutIsClearedForFollowingPlainShadow() {
        CutoutCanvas c = new CutoutCanvas();
        c.begin(400f, 300f);
        c.drawOuterShadow(50f, 40f, 100f, 40f, Radii.all(8f), new Shadow(0f, 4f, 5f, 0f, 0x80000000));
        c.drawShadow(50f, 40f, 100f, 40f, Radii.all(8f), new Shadow(0f, 10f, 3f, 0f, 0x80000000));
        c.end();
        assertFalse(c.active);
    }
}

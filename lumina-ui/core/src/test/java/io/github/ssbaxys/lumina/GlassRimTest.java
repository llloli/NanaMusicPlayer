package io.github.ssbaxys.lumina;

import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextureRef;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 玻璃边缘：有当前元素的模糊背景时走后端折射，否则退回渐变描边。 */
class GlassRimTest {

    static final class RimCanvas extends TestSupport.RecordingCanvas {
        int rimCalls;
        float[] args;

        @Override
        protected TextureRef captureBackdrop(float radius) {
            return TextureRef.of("lumina:blur");
        }

        @Override
        protected boolean backdropBlurAvailable() {
            return true;
        }

        @Override
        protected boolean paintGlassRim(TextureRef backdrop, float x0, float y0, float x1, float y1,
                                        float rTL, float rTR, float rBR, float rBL,
                                        float width, int tint) {
            rimCalls++;
            args = new float[]{x0, y0, x1, y1, rTL, rTR, rBR, rBL, width};
            return true;
        }
    }

    @Test
    void glassRimUsesCapturedBackdropAndConsumesIt() {
        RimCanvas c = new RimCanvas();
        c.begin(200f, 100f);
        c.drawBackdropBlur(10f, 10f, 64f, 32f, Radii.all(8f), 3f);
        c.drawGlassRim(10f, 10f, 64f, 32f, Radii.all(8f), 1f);
        c.end();
        assertEquals(1, c.rimCalls);
        assertArrayEquals(new float[]{10f, 10f, 74f, 42f, 8f, 8f, 8f, 8f, 1f}, c.args, 0.001f);
        assertFalse(c.ops.stream().anyMatch(o -> o.startsWith("shape ")), "backend rim must replace the fallback");
    }

    @Test
    void glassRimFallsBackWithoutBackdrop() {
        RimCanvas c = new RimCanvas();
        c.begin(200f, 100f);
        c.drawGlassRim(10f, 10f, 64f, 32f, Radii.all(8f), 1f);
        c.end();
        assertEquals(0, c.rimCalls);
        assertTrue(c.ops.stream().anyMatch(o -> o.startsWith("shape ")), c.ops.toString());
    }

    @Test
    void clearingBackdropPreventsRimFromUsingIt() {
        RimCanvas c = new RimCanvas();
        c.begin(200f, 100f);
        c.drawBackdropBlur(10f, 10f, 64f, 32f, Radii.all(8f), 3f);
        c.clearBackdropBlur();
        c.drawGlassRim(10f, 10f, 64f, 32f, Radii.all(8f), 1f);
        c.end();
        assertEquals(0, c.rimCalls);
        assertTrue(c.ops.stream().anyMatch(o -> o.startsWith("shape ")), c.ops.toString());
    }
}

package io.github.ssbaxys.lumina;

import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextureRef;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 圆角纹理：后端 SDF 遮罩优先，缺失时回退到分条裁剪。 */
class RoundedTextureTest {

    static final class MaskCanvas extends TestSupport.RecordingCanvas {
        boolean called;
        float[] args;
        int tint;

        @Override
        protected boolean paintRoundedTexture(TextureRef texture, float x0, float y0, float x1, float y1,
                                              float u0, float v0, float u1, float v1,
                                              float rTL, float rTR, float rBR, float rBL, int tint) {
            this.called = true;
            this.tint = tint;
            this.args = new float[]{x0, y0, x1, y1, u0, v0, u1, v1, rTL, rTR, rBR, rBL};
            return true;
        }
    }

    @Test
    void roundedTextureUsesBackendMaskWhenAvailable() {
        MaskCanvas c = new MaskCanvas();
        c.begin(200, 100);
        c.multiplyOpacity(0.5f);
        c.save();
        c.scale(2f, 2f);
        c.drawTextureRoundedAA(TextureRef.of("test:pic"), 10f, 10f, 20f, 10f,
                0.1f, 0.2f, 0.9f, 0.8f, Radii.all(5f), 0xFFFFFFFF);
        c.restore();
        c.end();
        assertTrue(c.called);
        assertArrayEquals(new float[]{20f, 20f, 60f, 40f, 0.1f, 0.2f, 0.9f, 0.8f, 10f, 10f, 10f, 10f},
                c.args, 0.001f);
        assertEquals(Color.mulAlpha(0xFFFFFFFF, 0.5f), c.tint);
        assertEquals(0, c.ops.stream().filter(o -> o.startsWith("tex")).count(),
                "mask hook must replace the strip fallback");
    }

    @Test
    void roundedTextureFallsBackToStripsWithoutBackendMask() {
        TestSupport.RecordingCanvas c = new TestSupport.RecordingCanvas();
        c.begin(200, 100);
        c.drawTextureRoundedAA(TextureRef.of("test:pic"), 10f, 10f, 50f, 50f,
                0f, 0f, 1f, 1f, Radii.all(8f), 0xFFFFFFFF);
        c.end();
        assertTrue(c.ops.stream().anyMatch(o -> o.startsWith("tex test:pic")), c.ops.toString());
    }
}

package io.github.ssbaxys.lumina;

import io.github.ssbaxys.lumina.layout.Align;
import io.github.ssbaxys.lumina.layout.FlexLayout;
import io.github.ssbaxys.lumina.layout.StackLayout;
import io.github.ssbaxys.lumina.markup.Stylesheet;
import io.github.ssbaxys.lumina.node.UiRoot;
import io.github.ssbaxys.lumina.render.Brush;
import io.github.ssbaxys.lumina.render.Radii;
import io.github.ssbaxys.lumina.render.TextureRef;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.style.Theme;
import io.github.ssbaxys.lumina.widget.Panel;
import io.github.ssbaxys.lumina.widget.ScrollPanel;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Размытие фона и отсечение по скруглённой фигуре: запасной путь и путь со снимками кадра. */
class BlurClipTest {
    @BeforeAll
    static void init() {
        TestSupport.init();
    }

    /** Canvas, который умеет снимки кадра (как бэкенд загрузчика). */
    static final class SnapshotCanvas extends TestSupport.RecordingCanvas {
        final List<Float> blurs = new ArrayList<>();
        int snapshots;
        int slots = 4;
        float snapMinX = Float.MAX_VALUE;
        float snapMinY = Float.MAX_VALUE;
        float snapMaxX = -Float.MAX_VALUE;
        float snapMaxY = -Float.MAX_VALUE;

        @Override
        public void begin(float w, float h) {
            super.begin(w, h);
            snapMinX = Float.MAX_VALUE;
            snapMinY = Float.MAX_VALUE;
            snapMaxX = -Float.MAX_VALUE;
            snapMaxY = -Float.MAX_VALUE;
        }

        @Override
        protected void drawTextureQuadImpl(TextureRef texture, float x0, float y0, float x1, float y1,
                                           float x2, float y2, float x3, float y3,
                                           float u0, float v0, float u1, float v1,
                                           float u2, float v2, float u3, float v3, int tint) {
            if (texture.id().startsWith("lumina:snap/")) {
                snapMinX = Math.min(snapMinX, Math.min(Math.min(x0, x1), Math.min(x2, x3)));
                snapMinY = Math.min(snapMinY, Math.min(Math.min(y0, y1), Math.min(y2, y3)));
                snapMaxX = Math.max(snapMaxX, Math.max(Math.max(x0, x1), Math.max(x2, x3)));
                snapMaxY = Math.max(snapMaxY, Math.max(Math.max(y0, y1), Math.max(y2, y3)));
            }
            super.drawTextureQuadImpl(texture, x0, y0, x1, y1, x2, y2, x3, y3,
                    u0, v0, u1, v1, u2, v2, u3, v3, tint);
        }

        @Override
        protected TextureRef captureBackdrop(float radius) {
            blurs.add(radius);
            ops.add("capture-blur " + radius);
            return TextureRef.of("lumina:snap/blur");
        }

        @Override
        protected boolean backdropBlurAvailable() {
            return true;
        }

        @Override
        protected TextureRef captureSnapshot(int slot) {
            snapshots++;
            ops.add("capture-snapshot " + slot);
            return TextureRef.of("lumina:snap/" + slot);
        }

        @Override
        protected int snapshotSlots() {
            return slots;
        }
    }

    /** 支持 SDF 遮罩的后端：确认圆角裁剪走遮罩，而不是旧的快照三角扇回退。 */
    static final class MaskCanvas extends TestSupport.RecordingCanvas {
        int snapshots;
        boolean maskCalled;

        @Override
        protected TextureRef captureSnapshot(int slot) {
            snapshots++;
            return TextureRef.of("lumina:snap/" + slot);
        }

        @Override
        protected int snapshotSlots() {
            return 4;
        }

        @Override
        protected boolean paintRoundClipMask(TextureRef snap, float x0, float y0, float x1, float y1,
                                             float rTL, float rTR, float rBR, float rBL) {
            maskCalled = true;
            return true;
        }
    }

    private static long count(List<String> ops, String prefix) {
        return ops.stream().filter(o -> o.startsWith(prefix)).count();
    }

    @Test
    void blurFallsBackToFrostedTintWithoutBackend() {
        TestSupport.RecordingCanvas c = new TestSupport.RecordingCanvas();
        assertFalse(c.supportsBackdropBlur());
        assertFalse(c.supportsRoundClip());
        c.begin(200, 100);
        c.drawBackdropBlur(10, 10, 80, 40, Radii.all(8), 10f);
        c.end();
        assertTrue(count(c.ops, "shape") >= 1, c.ops.toString());
        assertEquals(0, count(c.ops, "tex"));
    }

    @Test
    void blurUsesBackendSnapshotWithScreenUvs() {
        SnapshotCanvas c = new SnapshotCanvas();
        assertTrue(c.supportsBackdropBlur());
        c.begin(200, 100);
        c.save();
        c.scale(2f, 2f);
        c.drawBackdropBlur(10, 10, 40, 20, Radii.ZERO, 6f);
        c.restore();
        c.end();
        assertEquals(List.of(12f), c.blurs, "radius scaled to screen pixels");
        assertEquals(1, count(c.ops, "tex lumina:snap/blur"));
    }

    @Test
    void elementWithBackdropBlurStyleBlursBeforeBackground() {
        Panel card = Panel.column().size(100, 60).style(b -> b
                .set(Styles.BACKDROP_BLUR, 8f)
                .set(Styles.RADIUS, Radii.all(10))
                .set(Styles.BACKGROUND, Brush.solid(0x40FFFFFF)));
        Panel host = Panel.box(new StackLayout(Align.START, Align.START)).add(card);
        UiRoot root = new UiRoot(host, Theme.dark());
        root.resize(300, 200);
        SnapshotCanvas c = new SnapshotCanvas();
        c.begin(300, 200);
        root.render(c, 0f);
        c.end();
        int blur = c.ops.indexOf("capture-blur 8.0");
        assertTrue(blur >= 0, c.ops.toString());
        assertTrue(c.ops.subList(blur, c.ops.size()).stream().anyMatch(o -> o.startsWith("tex lumina:snap/blur")));
        // фон рисуется после размытия
        assertTrue(c.ops.subList(blur, c.ops.size()).stream().anyMatch(o -> o.startsWith("shape")));
    }

    @Test
    void roundClipRestoresCornersFromSnapshot() {
        SnapshotCanvas c = new SnapshotCanvas();
        assertTrue(c.supportsRoundClip());
        c.begin(200, 100);
        c.save();
        c.clipRoundRect(10, 10, 100, 50, Radii.all(10));
        c.fillRect(0, 0, 200, 100, 0xFFFF0000);
        int before = (int) count(c.ops, "tex lumina:snap/0");
        c.restore();
        c.end();
        assertEquals(0, before, "corners are painted only on restore");
        assertEquals(1, c.snapshots);
        // 四个角各 8 个三角形，加上四条裁剪取整外扩的边条（各 2 个三角形）
        assertEquals(40, count(c.ops, "tex lumina:snap/0"));
    }

    @Test
    void roundClipRepaintsScissorOverscanFrame() {
        SnapshotCanvas c = new SnapshotCanvas();
        c.begin(200, 100);
        c.save();
        c.clipRoundRect(20, 20, 100, 50, Radii.all(10));
        c.fillRect(0, 0, 200, 100, 0xFFFF0000);
        c.restore();
        c.end();
        // 精确矩形是 (20,20)-(120,70)；裁剪取整会让子元素最多多画 1 个单位，所以快照补丁要向外盖一圈。
        assertEquals(19f, c.snapMinX, 0.001f);
        assertEquals(19f, c.snapMinY, 0.001f);
        assertEquals(121f, c.snapMaxX, 0.001f);
        assertEquals(71f, c.snapMaxY, 0.001f);
    }

    @Test
    void roundClipUsesAntialiasedMaskWhenBackendSupportsIt() {
        MaskCanvas c = new MaskCanvas();
        c.begin(200, 100);
        c.save();
        c.clipRoundRect(10, 10, 100, 50, Radii.all(10));
        c.fillRect(0, 0, 200, 100, 0xFFFF0000);
        c.restore();
        c.end();
        assertTrue(c.maskCalled);
        assertEquals(1, c.snapshots);
        assertEquals(0, count(c.ops, "tex lumina:snap/"), "mask path must skip the triangle fallback");
    }

    @Test
    void roundClipWithoutSlotsIsRectangular() {
        SnapshotCanvas c = new SnapshotCanvas();
        c.slots = 0;
        c.begin(200, 100);
        c.save();
        c.clipRoundRect(10, 10, 100, 50, Radii.all(10));
        c.fillRect(0, 0, 200, 100, 0xFFFF0000);
        c.restore();
        c.end();
        assertEquals(0, c.snapshots);
        assertTrue(count(c.ops, "clip 10.0,10.0,110.0,60.0") >= 1, c.ops.toString());
    }

    @Test
    void nestedRoundClipsUseSeparateSlots() {
        SnapshotCanvas c = new SnapshotCanvas();
        c.begin(200, 100);
        c.save();
        c.clipRoundRect(0, 0, 150, 90, Radii.all(8));
        c.save();
        c.clipRoundRect(10, 10, 60, 40, Radii.all(6));
        c.fillRect(0, 0, 200, 100, 0xFF00FF00);
        c.restore();
        // 内层圆角：角 + 四条边。
        assertEquals(40, count(c.ops, "tex lumina:snap/1"));
        assertEquals(0, count(c.ops, "tex lumina:snap/0"));
        c.restore();
        c.end();
        // 外层圆角：四个角；上、左两条边落在视口外被剔除，下、右两条边仍要补画。
        assertEquals(36, count(c.ops, "tex lumina:snap/0"));
    }

    @Test
    void scrollPanelClipsRoundedWhenAsked() {
        Panel content = Panel.box(FlexLayout.column()).size(80, 300);
        ScrollPanel scroll = new ScrollPanel(content).size(100, 80);
        scroll.style(b -> b.set(Styles.RADIUS, Radii.all(12)).set(Styles.CLIP_ROUNDED, true));
        Panel host = Panel.box(new StackLayout(Align.START, Align.START)).add(scroll);
        UiRoot root = new UiRoot(host, Theme.dark());
        root.resize(200, 200);
        SnapshotCanvas c = new SnapshotCanvas();
        c.begin(200, 200);
        root.render(c, 0f);
        c.end();
        assertEquals(1, c.snapshots, c.ops.toString());

        scroll.style(b -> b.set(Styles.CLIP_ROUNDED, false));
        root.tick(0f);
        c.snapshots = 0;
        c.begin(200, 200);
        root.render(c, 0f);
        c.end();
        assertEquals(0, c.snapshots);
    }

    @Test
    void cssBackdropFilterAndClipRounded() {
        Theme theme = Theme.dark();
        Stylesheet.parse(".card { backdrop-filter: blur(6px); clip-rounded: true; }").applyTo(theme);
        assertEquals(6f, theme.style("card").get(Styles.BACKDROP_BLUR), 1e-6);
        assertEquals(Boolean.TRUE, theme.style("card").get(Styles.CLIP_ROUNDED));
        Stylesheet.parse(".glass { backdrop-blur: 4; }").applyTo(theme);
        assertEquals(4f, theme.style("glass").get(Styles.BACKDROP_BLUR), 1e-6);
    }
}

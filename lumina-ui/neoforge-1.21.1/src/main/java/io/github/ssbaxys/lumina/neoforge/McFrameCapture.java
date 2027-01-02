package io.github.ssbaxys.lumina.neoforge;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.ssbaxys.lumina.render.TextureRef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

/**
 * Копии кадра для бэкенда: неразмытые снимки (точная маска скруглённого клипа) и размытая копия для
 * {@code Styles.BACKDROP_BLUR}. Основной буфер копируется в свой {@link TextureTarget} через
 * glBlitFramebuffer, размывается ванильной цепочкой {@code minecraft:shaders/post/blur.json}
 * (той же, что размывает фон меню) — сам кадр не меняется. Любая ошибка выключает размытие до конца сессии:
 * ядро рисует матовую подложку.
 */
final class McFrameCapture {
    private static final int GL_READ_FRAMEBUFFER = 36008;
    private static final int GL_DRAW_FRAMEBUFFER = 36009;
    private static final int GL_FRAMEBUFFER = 36160;
    private static final ResourceLocation BLUR = ResourceLocation.withDefaultNamespace("shaders/post/blur.json");
    static final int SLOTS = 8;

    /** Текстура-копия кадра; id нужен ядру только как ключ. V перевёрнут (у OpenGL ноль внизу). */
    record FrameTexture(String id, RenderTarget target) implements TextureRef {
    }

    private final TextureTarget[] slots = new TextureTarget[SLOTS];
    private final FrameTexture[] slotRefs = new FrameTexture[SLOTS];
    private TextureTarget blurTarget;
    private FrameTexture blurRef;
    private TextureTarget effectFrameTarget;
    private FrameTexture effectFrameRef;
    private PostChain blur;
    private boolean blurBroken;
    private boolean copyBroken;

    boolean blurAvailable() {
        return !blurBroken && !copyBroken;
    }

    boolean snapshotsAvailable() {
        return !copyBroken;
    }

    /** Неразмытая копия кадра в слот; {@code null} — не вышло. */
    TextureRef snapshot(int slot) {
        if (copyBroken || slot < 0 || slot >= SLOTS) {
            return null;
        }
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        try {
            TextureTarget t = slots[slot] = ensure(slots[slot], main);
            copy(main, t);
            if (slotRefs[slot] == null) {
                slotRefs[slot] = new FrameTexture("luminaui:frame/snapshot" + slot, t);
            }
            return slotRefs[slot];
        } catch (RuntimeException e) {
            copyBroken = true;
            return null;
        } finally {
            main.bindWrite(true);
        }
    }

    /**
     * 抓取当前主画面，供水痕等自研光学着色器采样。和裁剪用的快照槽分开保存，
     * 避免同一帧里裁剪栈还持有快照时被覆盖。返回的纹理原点在左下角。
     */
    TextureRef effectFrame() {
        return effectFrame(true);
    }

    /**
     * @param withMipmaps 是否需要为镜头景深/反射生成前几级 Mipmap。
     *                    雾气高斯模糊只采样第 0 级，可传 false 省掉一次 Mipmap 生成。
     */
    TextureRef effectFrame(boolean withMipmaps) {
        if (copyBroken) {
            return null;
        }
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        try {
            TextureTarget t = effectFrameTarget = ensure(effectFrameTarget, main);
            copy(main, t);
            // 先把写目标切回主画面，再处理纹理，避免纹理仍挂载在当前 FBO 上。
            main.bindWrite(true);
            if (withMipmaps) {
                mipmaps(t);
            } else {
                baseFilter(t);
            }
            if (effectFrameRef == null) {
                effectFrameRef = new FrameTexture("luminaui:frame/effect", t);
            }
            return effectFrameRef;
        } catch (RuntimeException e) {
            copyBroken = true;
            return null;
        } finally {
            main.bindWrite(true);
        }
    }

    /** 无 Mipmap 抓帧时恢复普通线性过滤，避免无完整 Mip 链时采样成黑色。 */
    private static void baseFilter(TextureTarget t) {
        GlStateManager._bindTexture(t.getColorTextureId());
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
    }

    /**
     * 为水痕等需要景深模糊的着色器生成 Mipmap。
     * 拖尾可在片元着色器中直接按 LOD 采样，比多次采样成本低。
     */
    private static void mipmaps(TextureTarget t) {
        GlStateManager._bindTexture(t.getColorTextureId());
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER,
                GL11.GL_LINEAR_MIPMAP_LINEAR);
        // 水痕景深只需前几级模糊；限制最高 mip 级别，避免每帧生成整条大分辨率 mip 链。
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 3);
        GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
    }

    /** Размытая копия кадра; {@code radius} — в пикселях окна. */
    TextureRef blurred(float radius) {
        if (!blurAvailable()) {
            return null;
        }
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = mc.getMainRenderTarget();
        try {
            // Half-resolution target: the blur pass touches ~4x fewer pixels and the result
            // is upscaled with linear filtering (visually identical for a frosted panel).
            TextureTarget t = blurTarget = ensureHalf(blurTarget, main);
            copy(main, t);
            if (blur == null) {
                blur = new PostChain(mc.getTextureManager(), mc.getResourceManager(), t, BLUR);
                blur.resize(t.width, t.height);
            }
            // Radius is in texture pixels now, so halve it to keep the same visual strength.
            blur.setUniform("Radius", Math.max(1f, Math.min(radius * 0.5f, 64f)));
            blur.process(0f);
            opaqueAlpha(t);
            if (blurRef == null) {
                blurRef = new FrameTexture("luminaui:frame/blur", t);
            }
            return blurRef;
        } catch (Exception e) {
            blurBroken = true;
            closeBlur();
            return null;
        } finally {
            main.bindWrite(true);
        }
    }

    /** Half-resolution target used for the blur pass. */
    private TextureTarget ensureHalf(TextureTarget t, RenderTarget main) {
        int width = Math.max(1, main.width / 2);
        int height = Math.max(1, main.height / 2);
        if (t == null) {
            t = new TextureTarget(width, height, false, Minecraft.ON_OSX);
            t.setFilterMode(GL11.GL_LINEAR);
        } else if (t.width != width || t.height != height) {
            t.resize(width, height, Minecraft.ON_OSX);
            if (blur != null) {
                blur.resize(width, height);
            }
        }
        return t;
    }

    /** Цель размера основного буфера; при смене размера окна пересоздаётся вместе с цепочкой размытия. */
    private TextureTarget ensure(TextureTarget t, RenderTarget main) {
        if (t == null) {
            t = new TextureTarget(main.width, main.height, false, Minecraft.ON_OSX);
            t.setFilterMode(GL11.GL_LINEAR);
        } else if (t.width != main.width || t.height != main.height) {
            t.resize(main.width, main.height, Minecraft.ON_OSX);
            if (t == blurTarget && blur != null) {
                blur.resize(main.width, main.height);
            }
        }
        return t;
    }

    private static void copy(RenderTarget from, RenderTarget to) {
        GlStateManager._glBindFramebuffer(GL_READ_FRAMEBUFFER, from.frameBufferId);
        GlStateManager._glBindFramebuffer(GL_DRAW_FRAMEBUFFER, to.frameBufferId);
        GlStateManager._glBlitFrameBuffer(0, 0, from.width, from.height, 0, 0, to.width, to.height,
                GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, 0);
        opaqueAlpha(to);
    }

    /** Альфа кадра бывает любой (её пишет смешивание GUI): делаем копию непрозрачной. */
    private static void opaqueAlpha(RenderTarget t) {
        t.bindWrite(false);
        RenderSystem.colorMask(false, false, false, true);
        RenderSystem.clearColor(0f, 0f, 0f, 1f);
        RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.clearColor(0f, 0f, 0f, 0f);
    }

    private void closeBlur() {
        if (blur != null) {
            blur.close();
            blur = null;
        }
    }

    /** Освободить буферы (экран закрыт). */
    void close() {
        closeBlur();
        for (int i = 0; i < SLOTS; i++) {
            if (slots[i] != null) {
                slots[i].destroyBuffers();
                slots[i] = null;
                slotRefs[i] = null;
            }
        }
        if (blurTarget != null) {
            blurTarget.destroyBuffers();
            blurTarget = null;
            blurRef = null;
        }
        if (effectFrameTarget != null) {
            effectFrameTarget.destroyBuffers();
            effectFrameTarget = null;
            effectFrameRef = null;
        }
    }
}

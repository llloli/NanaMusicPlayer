package com.nana.musicplayer.client.weather.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

/**
 * 水痕多通道渲染使用的离屏目标。
 *
 * <p>普通 {@code TextureTarget} 使用 RGBA8，用来存高度场会在法线和折射上产生明显台阶；
 * 这里使用 RGBA16F，方便镜头/玻璃通道保存连续的高度、覆盖率和湿润度。</p>
 */
final class WaterFilmTarget extends RenderTarget {
    WaterFilmTarget() {
        super(false);
    }

    @Override
    public void createBuffers(int width, int height, boolean useDepth) {
        RenderSystem.assertOnRenderThreadOrInit();
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Water film target size must be positive: "
                    + width + "x" + height);
        }
        this.width = width;
        this.height = height;
        this.viewWidth = width;
        this.viewHeight = height;
        this.frameBufferId = GL30.glGenFramebuffers();
        this.colorTextureId = GL11.glGenTextures();

        GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.colorTextureId);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, width, height, 0,
                GL11.GL_RGBA, GL11.GL_FLOAT, 0);
        this.filterMode = GL11.GL_LINEAR;

        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, this.frameBufferId);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, this.colorTextureId, 0);
        this.checkStatus();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
    }
}

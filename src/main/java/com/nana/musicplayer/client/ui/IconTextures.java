package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.NanaMusicPlayer;
import io.github.ssbaxys.lumina.Lumina;
import io.github.ssbaxys.lumina.render.Images;
import io.github.ssbaxys.lumina.render.TextureRef;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;

import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 把界面图标统一预加载为 Lumina 动态纹理。
 *
 * <p>动态纹理在上传时会设置 GL_LINEAR，因此图标不再需要逐个放置 {@code .png.mcmeta}。
 * Markup 里直接引用动态 id（{@code luminaui:dynamic/nanamusicplayer/icons/<name>.png}），
 * Java 代码则通过 {@link #ref(String)} 用原来的资源 id 或文件名取到同一张纹理。</p>
 */
final class IconTextures {
    private static final String ICON_DIR = "textures/gui/icons";
    private static final String RESOURCE_PREFIX = NanaMusicPlayer.MODID + ":" + ICON_DIR + "/";
    private static final String KEY_PREFIX = "nanamusicplayer/icons/";
    private static final String DYNAMIC_PREFIX = "luminaui:dynamic/" + KEY_PREFIX;
    private static final Map<String, TextureRef> TEXTURES = new ConcurrentHashMap<>();
    private static volatile boolean loaded;

    private IconTextures() {
    }

    /** 按完整资源 id、动态 id 或文件名取图标纹理；找不到时退回资源 id。 */
    static TextureRef ref(String resourceOrName) {
        if (resourceOrName == null || resourceOrName.isBlank()) {
            return null;
        }
        ensureLoaded();
        TextureRef ref = TEXTURES.get(nameOf(resourceOrName));
        return ref != null ? ref : TextureRef.of(resourceOrName);
    }

    /** 在打开主界面前一次性上传 icons 目录下的全部 PNG。 */
    static synchronized void ensureLoaded() {
        if (loaded || !Lumina.isInitialized() || Minecraft.getInstance() == null) {
            return;
        }
        var manager = Minecraft.getInstance().getResourceManager();
        if (manager == null) {
            return;
        }
        Map<ResourceLocation, Resource> files = manager.listResources(ICON_DIR,
                id -> NanaMusicPlayer.MODID.equals(id.getNamespace())
                        && id.getPath().endsWith(".png"));
        if (files.isEmpty()) {
            return; // 资源尚未就绪时留待下次重试
        }
        int failed = 0;
        String prefix = ICON_DIR + "/";
        for (var entry : files.entrySet()) {
            String path = entry.getKey().getPath();
            if (!path.startsWith(prefix)) {
                continue;
            }
            String name = path.substring(prefix.length());
            if (name.indexOf('/') >= 0) {
                continue; // 只处理 icons 根目录的图标
            }
            try (InputStream input = entry.getValue().open()) {
                Images.Pixels pixels = Images.decode(input.readAllBytes());
                TextureRef ref = Images.upload(KEY_PREFIX + name, pixels);
                if (ref != null) {
                    TEXTURES.put(name, ref);
                } else {
                    failed++;
                }
            } catch (Exception e) {
                failed++;
                NanaMusicPlayer.LOGGER.warn("[music] icon load failed: {}", entry.getKey(), e);
            }
        }
        if (failed > 0) {
            NanaMusicPlayer.LOGGER.warn("[music] {} icon(s) failed to upload", failed);
        }
        loaded = true;
    }

    private static String nameOf(String id) {
        if (id.startsWith(RESOURCE_PREFIX)) {
            return id.substring(RESOURCE_PREFIX.length());
        }
        if (id.startsWith(DYNAMIC_PREFIX)) {
            return id.substring(DYNAMIC_PREFIX.length());
        }
        int slash = id.lastIndexOf('/');
        return slash >= 0 ? id.substring(slash + 1) : id;
    }
}

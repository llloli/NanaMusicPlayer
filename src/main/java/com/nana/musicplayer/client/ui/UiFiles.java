package com.nana.musicplayer.client.ui;

import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 内置的 Lumina UI 文件：布局和样式表位于 jar 内的
 * {@code assets/nanamusicplayer/ui/}。
 *
 * <p>{@link #read(String)} 被注册为标记资源加载器，始终返回 jar 内的副本；因此修改 UI 后
 * 必须重新构建模组并重启游戏（不再支持外置 UI 文件或热重载）。</p>
 */
public final class UiFiles {
    private static final String MOD_PREFIX = "nanamusicplayer:";
    /** 内置 UI 文件名，相对于 {@code assets/nanamusicplayer/}。 */
    private static final String[] BUNDLED = {
            "ui/player_main.html",
            "ui/player_main.css",
            "ui/image_picker.html",
            "ui/image_picker.css",
    };

    private UiFiles() {
    }

    /** 模组数据目录：{@code <game dir>/nanamusicplayer}。 */
    public static Path directory() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("nanamusicplayer");
    }

    /** UI 文件只随 jar 内置；此方法为现有调用点保留。 */
    public static synchronized void ensureExtracted() {
        // 空操作：不再解压任何 UI 文件
    }

    /** {@code Markup.Resources} 实现：始终读取 jar 内的资源。 */
    public static String read(String id) {
        String name = id.startsWith(MOD_PREFIX) ? id.substring(MOD_PREFIX.length()) : id;
        byte[] data = bundled(name);
        return data == null ? null : new String(data, StandardCharsets.UTF_8);
    }

    private static byte[] bundled(String name) {
        String path = "/assets/nanamusicplayer/" + name;
        try (InputStream in = UiFiles.class.getResourceAsStream(path)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
    }
}

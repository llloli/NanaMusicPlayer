package com.nana.musicplayer.music;

import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 已下载音乐的本地缓存目录结构：
 *
 * <pre>
 * &lt;gameDir&gt;/nanamusicplayer/cache/
 * ├── songs/          已下载的音频文件（"&lt;mid&gt;_&lt;quality&gt;.&lt;ext&gt;"）
 * ├── covers/         已下载的封面图片（按 URL 哈希命名）
 * ├── meta/           登录、最近播放、音质、可播放性、消息与曲库 JSON
 * └── lyrics/         已下载的歌词文件
 * </pre>
 */
public final class MusicCache {
    private MusicCache() {
    }

    /** Mod 根目录：{@code <gameDir>/nanamusicplayer}。 */
    public static Path modDir() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("nanamusicplayer");
    }

    /** 所选播放器卡片背景图片的副本。 */
    public static Path backgroundDir() {
        return modDir().resolve("background");
    }

    /** 本 mod 的数据根目录。 */
    public static Path root() {
        return modDir().resolve("cache");
    }

    /** 已下载的音频文件。 */
    public static Path cacheDir() {
        return root().resolve("songs");
    }

    public static Path coversDir() {
        return root().resolve("covers");
    }

    public static Path metaDir() {
        return root().resolve("meta");
    }

    /** 已下载/缓存的歌词文件。 */
    public static Path lyricsDir() {
        return root().resolve("lyrics");
    }

    /** 旧目录结构每次启动只迁移一次。 */
    private static boolean legacyMigrated;
    /** 旧的明文隐私文件只需迁移一次。 */
    private static boolean privacyMigrated;

    /**
     * 将重组前的目录迁移到 {@code nanamusicplayer/}：
     * {@code nanamusicplayer_cache/{cache,covers,meta}} → {@code nanamusicplayer/cache/{songs,covers,meta}}，
     * {@code config/nanamusicplayer_api} → {@code nanamusicplayer/api}，
     * {@code config/nanamusicplayer/ui} → {@code nanamusicplayer/ui}；
     * 同时把旧位置配置的背景图复制到 mod 目录。
     */
    public static void migrateLegacy() {
        if (legacyMigrated) {
            return;
        }
        legacyMigrated = true;
        Path game = Minecraft.getInstance().gameDirectory.toPath();
        Path root = game.resolve("nanamusicplayer");
        Path oldCache = game.resolve("nanamusicplayer_cache");
        moveDirectory(oldCache.resolve("cache"), root.resolve("cache").resolve("songs"));
        moveDirectory(oldCache.resolve("covers"), root.resolve("cache").resolve("covers"));
        // 歌词以前放在 meta/ 内，现在单独保存在歌词目录中。
        moveDirectory(oldCache.resolve("meta").resolve("lyrics"), root.resolve("lyrics"));
        moveDirectory(oldCache.resolve("meta"), root.resolve("cache").resolve("meta"));
        moveDirectory(root.resolve("cache").resolve("meta").resolve("lyrics"), root.resolve("lyrics"));
        moveDirectory(game.resolve("config").resolve("nanamusicplayer_api"), root.resolve("api"));
        moveDirectory(game.resolve("config").resolve("nanamusicplayer").resolve("ui"), root.resolve("ui"));
        // 将已配置的背景图移入 mod 目录。
        moveBackgroundIntoModFolder();
    }

    /** 若已配置的背景图位于别处，则将其复制到 {@code nanamusicplayer/background}。 */
    private static void moveBackgroundIntoModFolder() {
        try {
            String configured = com.nana.musicplayer.config.MusicPlayerConfig.backgroundImage();
            if (configured == null || configured.isBlank()) {
                return;
            }
            Path source = Path.of(configured);
            if (!Files.isRegularFile(source)) {
                return;
            }
            Path targetDir = backgroundDir();
            if (source.toAbsolutePath().normalize().startsWith(targetDir.toAbsolutePath().normalize())) {
                return;
            }
            Files.createDirectories(targetDir);
            String name = source.getFileName().toString();
            int dot = name.lastIndexOf('.');
            String extension = dot >= 0 ? name.substring(dot).toLowerCase(java.util.Locale.ROOT) : ".png";
            Path target = targetDir.resolve("background" + extension);
            Files.copy(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            com.nana.musicplayer.config.MusicPlayerConfig.setBackgroundImage(target.toString());
        } catch (Exception error) {
            com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn("[music] background copy failed", error);
        }
    }

    private static void moveDirectory(Path from, Path to) {
        if (!Files.isDirectory(from)) {
            return;
        }
        try {
            if (!Files.exists(to)) {
                Files.createDirectories(to.getParent());
                Files.move(from, to);
                return;
            }
            try (var stream = Files.list(from)) {
                for (Path child : stream.toList()) {
                    Path target = to.resolve(child.getFileName().toString());
                    if (!Files.exists(target)) {
                        Files.move(child, target);
                    }
                }
            }
        } catch (Exception error) {
            com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn(
                    "[music] legacy directory move failed: {} -> {}", from, to, error);
        }
    }

    /** 目录不存在时创建；可安全地重复调用。 */
    public static void ensureDirs() {
        migrateLegacy();
        try {
            Files.createDirectories(cacheDir());
            Files.createDirectories(coversDir());
            Files.createDirectories(metaDir());
            Files.createDirectories(lyricsDir());
            Files.createDirectories(backgroundDir());
        } catch (Exception e) {
            com.nana.musicplayer.NanaMusicPlayer.LOGGER.error("Failed to create music cache directories", e);
        }
        migratePrivateFiles();
    }

    /**
     * 把旧版本留下的明文隐私文件提前加密。读取逻辑本身也会迁移，
     * 这里在启动时统一处理，避免未打开的功能对应的文件继续以明文留在磁盘。
     */
    private static synchronized void migratePrivateFiles() {
        if (privacyMigrated) {
            return;
        }
        privacyMigrated = true;
        try {
            Path meta = metaDir();
            LocalCrypto.readPrivate(meta.resolve("login.json"), "login");
            LocalCrypto.readPrivate(meta.resolve("recent.json"), "recent");
            LocalCrypto.readPrivate(meta.resolve("nickname.json"), "nickname");
            LocalCrypto.readPrivate(meta.resolve("messages.json"), "messages");
            LocalCrypto.readPrivate(meta.resolve("quality.json"), "quality");
            LocalCrypto.readPrivate(meta.resolve("playable-v2.json"), "playable");
            LocalCrypto.readPrivate(modDir().resolve("device.json"), "device");
            LocalCrypto.readPrivate(modDir().resolve("api").resolve("data").resolve("device.json"),
                    "device");
            try (var stream = Files.list(meta)) {
                for (Path file : stream.toList()) {
                    String name = file.getFileName().toString();
                    if (!Files.isRegularFile(file)) {
                        continue;
                    }
                    // 旧版歌单缓存写入时使用的临时文件也是明文，清理掉。
                    if (name.endsWith(".json.tmp")) {
                        Files.deleteIfExists(file);
                        continue;
                    }
                    if ("playlists.json".equals(name)
                            || (name.startsWith("songs_") && name.endsWith(".json"))) {
                        LocalCrypto.readPrivate(file, "library-cache");
                    }
                }
            }
        } catch (Exception error) {
            com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn(
                    "[privacy] failed to migrate legacy private files", error);
        }
    }

    /** 目录中文件的总大小（可通过过滤器跳过部分文件）。 */
    public static long dirSize(Path dir, java.util.function.Predicate<Path> filter) {
        if (dir == null || !Files.isDirectory(dir)) {
            return 0L;
        }
        try (var stream = Files.walk(dir)) {
            return stream.filter(Files::isRegularFile)
                    .filter(filter == null ? path -> true : filter)
                    .mapToLong(path -> {
                        try {
                            return Files.size(path);
                        } catch (Exception e) {
                            return 0L;
                        }
                    })
                    .sum();
        } catch (Exception e) {
            return 0L;
        }
    }

    /** 删除指定缓存目录内的所有文件（保留目录本身）。 */
    public static int clearDir(Path dir) {
        return clearDir(dir, null);
    }

    /** 删除匹配过滤器的文件（过滤器为 null 时删除全部文件）。 */
    public static int clearDir(Path dir, java.util.function.Predicate<Path> filter) {
        int removed = 0;
        try {
            if (Files.isDirectory(dir)) {
                try (var stream = Files.list(dir)) {
                    for (Path file : stream.toList()) {
                        if (Files.isRegularFile(file)
                                && (filter == null || filter.test(file))) {
                            Files.deleteIfExists(file);
                            removed++;
                        }
                    }
                }
            }
        } catch (Exception e) {
            com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn("[music] failed to clear cache {}", dir, e);
        }
        return removed;
    }

    /** 给定缓存名和扩展名（例如 "mp3"）对应的缓存音频路径。 */
    public static Path songFile(String mid, String extension) {
        return cacheDir().resolve(mid + "." + extension);
    }

    /** 给定封面 URL 对应的缓存封面文件。 */
    public static Path coverFile(String url) {
        return coversDir().resolve(Integer.toHexString(url.hashCode()) + ".covers");
    }
}

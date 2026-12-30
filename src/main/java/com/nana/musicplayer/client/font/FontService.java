package com.nana.musicplayer.client.font;

import com.nana.musicplayer.NanaMusicPlayer;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 字体目录扫描、Caxton 缓存识别与字体资源注册。
 *
 * <p>Caxton 是可选依赖；本类只通过反射加载 Caxton 后端，因此未安装 Caxton
 * 时不会触碰任何 Caxton 类型。</p>
 */
public final class FontService {

    public enum Target {
        UI,
        LYRIC
    }

    public static final String FOLLOW = "follow";
    public static final String FILE_PREFIX = "file:";
    /** 下拉框中已缓存字体的绿色。 */
    public static final int CACHED_COLOR = 0xFF2E9D4F;

    private static final String BACKEND_CLASS =
            "com.nana.musicplayer.client.font.caxton.CaxtonBackend";
    /**
     * Caxton 图集缓存哈希使用的参数文本。
     *
     * <p>手动字体固定为 msdf、shrinkage=16；其余保持 Caxton 默认值：
     * margin=4、range=4、invert=auto、max_mipmap=0。</p>
     *
     * <p>Caxton 用 {@code {:?}} 输出技术类型，因此 msdf 对应的空字符串会带上
     * 一对引号，实际参与哈希的文本是 {@code 16 4 4 auto 0""}。</p>
     */
    private static final String CACHE_OPTIONS = "16 4 4 auto 0\"\"";
    private static final byte[] CACHE_SALT = {(byte) 0xE6, 0x26, 0x69, 0x11};
    private static final List<String> FONT_EXTENSIONS = List.of(".ttf", ".otf");

    private static FontBackend backend;
    private static boolean backendResolved;
    private static final Map<String, Entry> LOADED = new HashMap<>();
    private static final EnumMap<Target, Entry> APPLIED = new EnumMap<>(Target.class);
    private static final Map<Path, CacheName> CACHE_NAMES = new HashMap<>();

    private FontService() {
    }

    private static synchronized FontBackend backend() {
        if (backendResolved) {
            return backend;
        }
        backendResolved = true;
        if (!ModList.get().isLoaded("caxton")) {
            return null;
        }
        try {
            Class<?> type = Class.forName(BACKEND_CLASS);
            backend = (FontBackend) type.getDeclaredConstructor().newInstance();
            NanaMusicPlayer.LOGGER.info("[font] Caxton font backend ready");
        } catch (Throwable error) {
            backend = null;
            NanaMusicPlayer.LOGGER.warn("[font] Caxton font backend unavailable: {}",
                    error.toString());
        }
        return backend;
    }

    /** 当前是否可以使用字体切换功能。 */
    public static boolean available() {
        return backend() != null;
    }

    /** 字体文件目录；不存在时会创建。 */
    public static Path fontsDirectory() {
        Path dir = fontsDirectoryPath();
        if (!Files.isDirectory(dir)) {
            try {
                Files.createDirectories(dir);
                NanaMusicPlayer.LOGGER.info("[font] created fonts directory {}", dir);
            } catch (IOException error) {
                NanaMusicPlayer.LOGGER.warn("[font] could not create fonts directory {}: {}",
                        dir, error.toString());
            }
        }
        return dir;
    }

    /** 仅返回字体目录路径，不进行文件系统写入；用于每帧的标签颜色判断。 */
    private static Path fontsDirectoryPath() {
        return FMLPaths.GAMEDIR.get().resolve("nanamusicplayer").resolve("fonts");
    }

    /** 下拉框的可选值，首项为跟随游戏字体。 */
    public static List<String> listValues() {
        List<String> values = new ArrayList<>();
        values.add(FOLLOW);
        List<Path> files = new ArrayList<>();
        Path dir = fontsDirectory();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path file : stream) {
                if (Files.isRegularFile(file) && isFontFile(file)) {
                    files.add(file);
                }
            }
        } catch (IOException error) {
            NanaMusicPlayer.LOGGER.warn("[font] could not scan {}: {}",
                    dir, error.toString());
        }
        files.sort(Comparator.comparing(
                path -> path.getFileName().toString(),
                String.CASE_INSENSITIVE_ORDER));
        for (Path file : files) {
            values.add(FILE_PREFIX + file.getFileName());
        }
        return values;
    }

    private static boolean isFontFile(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String extension : FONT_EXTENSIONS) {
            if (name.endsWith(extension)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isFollow(String value) {
        return value == null || value.isBlank() || FOLLOW.equals(value);
    }

    public static String fileName(String value) {
        if (value == null || !value.startsWith(FILE_PREFIX)) {
            return null;
        }
        String name = value.substring(FILE_PREFIX.length());
        return name.isBlank() ? null : name;
    }

    /** 解析字体选择值对应的文件；不存在或路径不安全时返回 null。 */
    public static Path fileFor(String value) {
        String name = fileName(value);
        if (name == null || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                || name.indexOf(':') >= 0 || name.contains("..")) {
            return null;
        }
        Path file = fontsDirectoryPath().resolve(name);
        return Files.isRegularFile(file) && isFontFile(file) ? file : null;
    }

    public static String label(String value) {
        String name = fileName(value);
        return name == null ? "跟随游戏" : name;
    }

    /** 下拉框逐项颜色；只有已缓存字体返回绿色，其余返回 null 保持主题色。 */
    public static Integer labelColor(String value) {
        if (fileName(value) == null || !isCached(value)) {
            return null;
        }
        return CACHED_COLOR;
    }

    public static String loadMenuValue(String value) {
        if (isFollow(value)) {
            return FOLLOW;
        }
        return fileFor(value) == null ? FOLLOW : value;
    }

    /** 判断字体的 Caxton 图集缓存是否已存在。 */
    public static boolean isCached(String value) {
        Path file = fileFor(value);
        if (file == null) {
            return false;
        }
        String cacheName = cacheFileName(file);
        return cacheName != null
                && Files.isRegularFile(cacheDirectory().resolve(cacheName));
    }

    private static Path cacheDirectory() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("caxton_cache");
    }

    private static String cacheFileName(Path file) {
        try {
            long size = Files.size(file);
            long modified = Files.getLastModifiedTime(file).toMillis();
            CacheName known = CACHE_NAMES.get(file);
            if (known != null && known.size == size && known.modified == modified) {
                return known.name;
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(Files.readAllBytes(file));
            digest.update(CACHE_OPTIONS.getBytes(StandardCharsets.US_ASCII));
            digest.update(CACHE_SALT);
            String name = Base64.getUrlEncoder().encodeToString(digest.digest()) + ".zz";
            CACHE_NAMES.put(file, new CacheName(size, modified, name));
            return name;
        } catch (IOException | NoSuchAlgorithmException error) {
            NanaMusicPlayer.LOGGER.warn("[font] could not hash font {}: {}",
                    file, error.toString());
            return null;
        }
    }

    /**
     * 在后台线程加载字体。此方法不修改界面状态，也不注册字体资源。
     */
    public static LoadedFont load(String value) throws Exception {
        FontBackend current = backend();
        if (current == null) {
            throw new IllegalStateException("未安装 Caxton");
        }
        Path file = fileFor(value);
        if (file == null) {
            throw new IOException("字体文件不存在或无法读取");
        }
        String name = file.getFileName().toString();
        NanaMusicPlayer.LOGGER.info("[font] loading {} from {}", name, file);
        LoadedFont loaded = current.load(file, name);
        NanaMusicPlayer.LOGGER.info("[font] loaded {}", name);
        return loaded;
    }

    /** 返回已在内存中的字体；没有时返回 null。 */
    public static LoadedFont findLoaded(String value) {
        Entry entry = LOADED.get(value);
        return entry == null ? null : entry.font;
    }

    /**
     * 将已加载字体挂到 UI 或歌词目标上，并释放该目标此前占用的字体。
     *
     * @return 实际被采用的字体；若同一文件已经被另一目标加载，会复用已有实例
     */
    public static LoadedFont attach(Target target, String value, LoadedFont loaded) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(loaded, "loaded");
        Entry entry = LOADED.get(value);
        if (entry == null) {
            entry = new Entry(value, loaded);
            LOADED.put(value, entry);
        } else if (entry.font != loaded) {
            closeQuietly(loaded);
        }
        Entry previous = APPLIED.get(target);
        if (previous == entry) {
            return entry.font;
        }
        if (previous != null) {
            release(previous);
        }
        entry.users++;
        APPLIED.put(target, entry);
        return entry.font;
    }

    /** 取消目标的字体占用，回到跟随游戏字体。 */
    public static void clearTarget(Target target) {
        Entry previous = APPLIED.remove(target);
        if (previous != null) {
            release(previous);
        }
    }

    /** 当前目标实际应用的字体值；没有时为 follow。 */
    public static String currentKey(Target target) {
        Entry entry = APPLIED.get(target);
        return entry == null ? FOLLOW : entry.key;
    }

    /** 释放全部已加载字体。调用方应先清除 Lumina 字体覆盖和歌词字形来源。 */
    public static void resetAll() {
        List<Entry> entries = new ArrayList<>(LOADED.values());
        LOADED.clear();
        APPLIED.clear();
        for (Entry entry : entries) {
            closeQuietly(entry.font);
        }
    }

    private static void release(Entry entry) {
        entry.users--;
        if (entry.users <= 0) {
            LOADED.remove(entry.key, entry);
            closeQuietly(entry.font);
        }
    }

    private static void closeQuietly(LoadedFont font) {
        try {
            font.close();
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[font] could not close loaded font: {}",
                    error.toString());
        }
    }

    private static final class Entry {
        final String key;
        final LoadedFont font;
        int users;

        Entry(String key, LoadedFont font) {
            this.key = key;
            this.font = font;
        }
    }

    private record CacheName(long size, long modified, String name) {
    }
}

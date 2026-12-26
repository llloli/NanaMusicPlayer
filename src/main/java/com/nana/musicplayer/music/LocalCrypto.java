package com.nana.musicplayer.music;

import com.nana.musicplayer.NanaMusicPlayer;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

/**
 * 本地隐私数据的加密层。
 *
 * <p>敏感文件用 AES-256-GCM 加密后再写到磁盘，每个文件使用独立的随机 IV，
 * 并通过 {@code context} 作为 AAD 绑定文件用途。主密钥不再和密文一起放在游戏实例
 * 的 {@code cache/meta/privacy.key}，而是保存在用户私有数据目录、按实例隔离的
 * {@code NanaMusicPlayer/instances/<instance-id>/privacy.key}（Windows 的根目录为
 * {@code %LOCALAPPDATA%}，Linux 为 XDG 数据目录，macOS 为 Application Support）。
 * 实例 ID 是非敏感随机值，保存在游戏实例的 {@code nanamusicplayer/privacy.id}，
 * 因此多个游戏实例不会因为主密钥路径相同而互相覆盖。在 Windows 上主密钥优先用
 * 当前用户的 DPAPI 保护，其它平台退化为仅当前用户可读的密钥文件。</p>
 *
 * <p>旧版本放在 {@code cache/meta/privacy.key} 的主密钥会在第一次读取时被迁移
 * 到新位置，迁移成功后删除旧文件；即使旧主密钥与已有新密钥不同，也会把旧密钥
 * 备份到新目录而不是覆盖新密钥。</p>
 *
 * <p>读取到旧版本的明文文件时，会在读取后原地改写为密文；写入失败时保留
 * 旧文件，不会把明文传给调用方以外的持久层。</p>
 */
public final class LocalCrypto {
    private static final String DATA_PREFIX = "NANA1:";
    private static final String KEY_DPAPI_PREFIX = "DPAPI1:";
    private static final String KEY_RAW_PREFIX = "RAW1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int KEY_BYTES = 32;
    private static final int TAG_BITS = 128;
    private static final String KEY_FILE = "privacy.key";
    /** 游戏实例内只保存非敏感的实例 ID，真正的密钥在用户私有目录。 */
    private static final String KEY_ID_FILE = "privacy.id";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Object KEY_LOCK = new Object();

    private static volatile SecretKey key;

    private LocalCrypto() {
    }

    /** 读取一个隐私文件；旧明文会自动迁移为密文。 */
    public static String readPrivate(Path file, String context) {
        if (file == null) {
            return null;
        }
        try {
            if (!Files.isRegularFile(file)) {
                return null;
            }
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            if (raw.startsWith(DATA_PREFIX)) {
                String plain = decryptString(raw, context);
                if (plain == null) {
                    NanaMusicPlayer.LOGGER.warn("[privacy] failed to decrypt {}", file.getFileName());
                }
                return plain;
            }
            if (!raw.isEmpty()) {
                // 兼容旧版本明文；读取后立即迁移，避免旧数据继续以明文留在磁盘。
                writePrivate(file, raw, context);
            }
            return raw;
        } catch (Exception error) {
            NanaMusicPlayer.LOGGER.warn("[privacy] failed to read {}", file.getFileName(), error);
            return null;
        }
    }

    /** 加密并原子写入一个隐私文件；写入失败时返回 false。 */
    public static boolean writePrivate(Path file, String plaintext, String context) {
        if (file == null || plaintext == null) {
            return false;
        }
        String encrypted = encryptString(plaintext, context);
        if (encrypted == null) {
            return false;
        }
        try {
            writeAtomically(file, encrypted);
            return true;
        } catch (Exception error) {
            NanaMusicPlayer.LOGGER.warn("[privacy] failed to write {}", file.getFileName(), error);
            return false;
        }
    }

    /** 加密字符串。返回 null 表示密钥不可用或加密失败。 */
    public static String encryptString(String plaintext, String context) {
        if (plaintext == null) {
            return null;
        }
        SecretKey secret = key();
        if (secret == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, secret, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(context(context));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(ciphertext, 0, packed, iv.length, ciphertext.length);
            return DATA_PREFIX + Base64.getEncoder().encodeToString(packed);
        } catch (Exception error) {
            NanaMusicPlayer.LOGGER.warn("[privacy] encryption failed", error);
            return null;
        }
    }

    /** 解密字符串。格式不符、密钥不匹配或密文损坏时返回 null。 */
    public static String decryptString(String encoded, String context) {
        if (encoded == null || !encoded.startsWith(DATA_PREFIX)) {
            return null;
        }
        SecretKey secret = key();
        if (secret == null) {
            return null;
        }
        try {
            byte[] packed = Base64.getDecoder().decode(encoded.substring(DATA_PREFIX.length()));
            if (packed.length < IV_BYTES + 16) {
                return null;
            }
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, secret,
                    new GCMParameterSpec(TAG_BITS, Arrays.copyOf(packed, IV_BYTES)));
            cipher.updateAAD(context(context));
            byte[] plain = cipher.doFinal(packed, IV_BYTES, packed.length - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception error) {
            return null;
        }
    }

    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(DATA_PREFIX);
    }

    private static SecretKey key() {
        SecretKey current = key;
        if (current != null) {
            return current;
        }
        synchronized (KEY_LOCK) {
            if (key == null) {
                key = loadOrCreateKey();
            }
            return key;
        }
    }

    private static SecretKey loadOrCreateKey() {
        try {
            Path appDataDir = userDataDirectory();
            String keyId = instanceKeyId();
            Path instancesDir = appDataDir.resolve("instances");
            Path keyDir = instancesDir.resolve(keyId);
            ensurePrivateDirectory(appDataDir);
            ensurePrivateDirectory(instancesDir);
            ensurePrivateDirectory(keyDir);
            Path file = keyDir.resolve(KEY_FILE);
            // 旧版本的主密钥位于游戏实例 cache/meta 下；迁移失败时不要生成新密钥，
            // 否则用户已有的加密数据会永久无法解密。
            migrateLegacyKey(MusicCache.metaDir().resolve(KEY_FILE), file);
            if (Files.isRegularFile(file)) {
                String raw = Files.readString(file, StandardCharsets.UTF_8).trim();
                byte[] loaded = decodeKey(raw);
                if (loaded != null) {
                    return new SecretKeySpec(loaded, "AES");
                }
                NanaMusicPlayer.LOGGER.warn(
                        "[privacy] privacy key is unreadable; generating a new key and backing up the old one");
                backupInvalidKey(file);
            } else if (Files.exists(file)) {
                NanaMusicPlayer.LOGGER.warn("[privacy] privacy key path is not a regular file");
                return null;
            }

            byte[] generated = new byte[KEY_BYTES];
            RANDOM.nextBytes(generated);
            writeAtomically(file, encodeKey(generated));
            return new SecretKeySpec(generated, "AES");
        } catch (Throwable error) {
            NanaMusicPlayer.LOGGER.warn("[privacy] failed to load or create the privacy key", error);
            return null;
        }
    }

    /** 用户私有数据根目录；与游戏实例/模组目录分离。 */
    private static Path userDataDirectory() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String userHome = System.getProperty("user.home", "");
        Path base;
        if (os.contains("win")) {
            String localAppData = System.getenv("LOCALAPPDATA");
            if (localAppData != null && !localAppData.isBlank()) {
                base = Path.of(localAppData);
            } else if (!userHome.isBlank()) {
                base = Path.of(userHome, "AppData", "Local");
            } else {
                throw new IllegalStateException("Cannot resolve LOCALAPPDATA");
            }
        } else if (os.contains("mac")) {
            if (userHome.isBlank()) {
                throw new IllegalStateException("Cannot resolve user.home");
            }
            base = Path.of(userHome, "Library", "Application Support");
        } else {
            String xdgDataHome = System.getenv("XDG_DATA_HOME");
            if (xdgDataHome != null && !xdgDataHome.isBlank()) {
                base = Path.of(xdgDataHome);
            } else if (!userHome.isBlank()) {
                base = Path.of(userHome, ".local", "share");
            } else {
                throw new IllegalStateException("Cannot resolve user data directory");
            }
        }
        return base.resolve("NanaMusicPlayer");
    }

    /**
     * 每个游戏实例一个稳定 ID。ID 不是密钥，放在实例目录里是为了实例移动/复制后
     * 仍能找到同一个外部密钥；真正的主密钥不随实例目录一起被同步或打包。
     */
    private static String instanceKeyId() throws IOException {
        Path idFile = MusicCache.modDir().resolve(KEY_ID_FILE);
        if (Files.isRegularFile(idFile)) {
            String id = Files.readString(idFile, StandardCharsets.UTF_8).trim();
            if (id.matches("[A-Za-z0-9_-]{8,80}")) {
                return id;
            }
            NanaMusicPlayer.LOGGER.warn(
                    "[privacy] invalid privacy instance id; generating a new one");
        } else if (Files.exists(idFile)) {
            throw new IOException("Privacy id path is not a regular file: " + idFile);
        }
        String id = UUID.randomUUID().toString();
        writeAtomically(idFile, id);
        NanaMusicPlayer.LOGGER.info("[privacy] created privacy instance id at {}", idFile);
        return id;
    }

    /**
     * 把旧版 cache/meta/privacy.key 迁移到用户私有目录。
     * 新位置已有密钥时以新密钥为准；旧文件只会被删除或移到新目录作为备份，
     * 不会继续留在游戏实例里。
     */
    private static void migrateLegacyKey(Path legacy, Path target) throws IOException {
        if (!Files.isRegularFile(legacy)) {
            return;
        }
        if (!Files.isRegularFile(target)) {
            if (Files.exists(target)) {
                throw new IOException("New privacy key path is not a regular file: " + target);
            }
            String raw = Files.readString(legacy, StandardCharsets.UTF_8).trim();
            writeAtomically(target, raw);
            Files.deleteIfExists(legacy);
            NanaMusicPlayer.LOGGER.info("[privacy] migrated privacy key to {}", target);
            return;
        }
        String targetRaw = Files.readString(target, StandardCharsets.UTF_8).trim();
        String legacyRaw;
        try {
            legacyRaw = Files.readString(legacy, StandardCharsets.UTF_8).trim();
        } catch (IOException error) {
            Path backup = target.resolveSibling(KEY_FILE + ".legacy-"
                    + System.currentTimeMillis());
            Files.move(legacy, backup, StandardCopyOption.REPLACE_EXISTING);
            NanaMusicPlayer.LOGGER.warn(
                    "[privacy] could not read legacy key; moved it to {}", backup, error);
            return;
        }
        if (legacyRaw.equals(targetRaw)) {
            Files.deleteIfExists(legacy);
            NanaMusicPlayer.LOGGER.info("[privacy] removed legacy privacy key after migration");
            return;
        }
        Path backup = target.resolveSibling(KEY_FILE + ".legacy-"
                + System.currentTimeMillis());
        Files.move(legacy, backup, StandardCopyOption.REPLACE_EXISTING);
        NanaMusicPlayer.LOGGER.warn(
                "[privacy] legacy privacy key differs from current key; moved it to {}", backup);
    }

    private static void ensurePrivateDirectory(Path directory) {
        if (directory == null) {
            return;
        }
        try {
            Files.createDirectories(directory);
            PosixFileAttributeView view =
                    Files.getFileAttributeView(directory, PosixFileAttributeView.class);
            if (view != null) {
                view.setPermissions(PosixFilePermissions.fromString("rwx------"));
            }
        } catch (Exception ignored) {
            // Windows/POSIX 某些文件系统不支持该视图；密钥文件本身仍受保护。
        }
    }

    private static String encodeKey(byte[] keyBytes) {
        if (isWindows()) {
            try {
                byte[] wrapped = WindowsDpapi.protect(keyBytes);
                return KEY_DPAPI_PREFIX + Base64.getEncoder().encodeToString(wrapped);
            } catch (Throwable error) {
                NanaMusicPlayer.LOGGER.warn(
                        "[privacy] Windows DPAPI unavailable; falling back to a local key file", error);
            }
        }
        return KEY_RAW_PREFIX + Base64.getEncoder().encodeToString(keyBytes);
    }

    private static byte[] decodeKey(String raw) {
        try {
            if (raw.startsWith(KEY_DPAPI_PREFIX)) {
                if (!isWindows()) {
                    return null;
                }
                byte[] wrapped = Base64.getDecoder().decode(raw.substring(KEY_DPAPI_PREFIX.length()));
                byte[] unwrapped = WindowsDpapi.unprotect(wrapped);
                return unwrapped.length == KEY_BYTES ? unwrapped : null;
            }
            if (raw.startsWith(KEY_RAW_PREFIX)) {
                byte[] data = Base64.getDecoder().decode(raw.substring(KEY_RAW_PREFIX.length()));
                return data.length == KEY_BYTES ? data : null;
            }
        } catch (Throwable ignored) {
            // 无法解包或格式不合法：由调用方按损坏密钥处理。
        }
        return null;
    }

    private static void backupInvalidKey(Path file) {
        try {
            Path backup = file.resolveSibling(file.getFileName() + ".invalid-" + System.currentTimeMillis());
            Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING);
            NanaMusicPlayer.LOGGER.warn("[privacy] moved unreadable key to {}", backup.getFileName());
        } catch (Exception error) {
            NanaMusicPlayer.LOGGER.warn("[privacy] failed to back up unreadable key", error);
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static byte[] context(String context) {
        return context == null ? new byte[0] : context.getBytes(StandardCharsets.UTF_8);
    }

    private static void writeAtomically(Path target, String text) throws IOException {
        Path absolute = target.toAbsolutePath();
        Path parent = absolute.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = Files.createTempFile(parent, absolute.getFileName().toString(), ".tmp");
        try {
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            restrictPermissions(tmp);
            try {
                Files.move(tmp, absolute, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException error) {
                Files.move(tmp, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void restrictPermissions(Path file) {
        try {
            PosixFileAttributeView view = Files.getFileAttributeView(file, PosixFileAttributeView.class);
            if (view != null) {
                view.setPermissions(PosixFilePermissions.fromString("rw-------"));
            }
        } catch (Exception ignored) {
            // Windows/POSIX 某些文件系统不支持该视图；加密本身仍然生效。
        }
    }

    /** Windows 用户级 DPAPI；只在 Windows 上实际加载 JNA 类。 */
    private static final class WindowsDpapi {
        private static final byte[] ENTROPY =
                "NanaMusicPlayer/privacy/v1".getBytes(StandardCharsets.UTF_8);

        private static byte[] protect(byte[] data) {
            return com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(
                    data, ENTROPY,
                    com.sun.jna.platform.win32.WinCrypt.CRYPTPROTECT_UI_FORBIDDEN,
                    "NanaMusicPlayer privacy key", null);
        }

        private static byte[] unprotect(byte[] data) {
            return com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(
                    data, ENTROPY,
                    com.sun.jna.platform.win32.WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, null);
        }
    }
}

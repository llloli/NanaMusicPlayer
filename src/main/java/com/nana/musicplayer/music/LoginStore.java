package com.nana.musicplayer.music;

import com.google.gson.Gson;
import com.nana.musicplayer.NanaMusicPlayer;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 持久化扫码登录凭据（uin、musickey、OAuth/refresh token），使会话在重启后仍然有效，
 * 并可在不重新扫码的情况下续期。
 *
 * <p>登录数据经 {@link LocalCrypto} 加密后写入磁盘，不再以明文 Cookie/令牌保存。
 * 删除登录时会移除该文件。</p>
 */
public final class LoginStore {
    private static final Gson GSON = new Gson();
    private static final String CONTEXT = "login";

    /** 保存的登录数据。 */
    public record Data(String uin, String musickey, String accessToken, String openid,
                       String refreshToken, String refreshKey, String encryptUin, long time) {
    }

    private LoginStore() {
    }

    /** 保存登录数据（覆盖旧数据），并保留已存储的加密 uin。 */
    public static void save(String uin, String musickey, String accessToken, String openid,
                            String refreshToken, String refreshKey) {
        Data old = load();
        save(uin, musickey, accessToken, openid, refreshToken, refreshKey,
                old == null ? "" : old.encryptUin());
    }

    /** 保存登录数据，包括加密 uin（收藏歌单 CGI 需要）。 */
    public static void save(String uin, String musickey, String accessToken, String openid,
                            String refreshToken, String refreshKey, String encryptUin) {
        try {
            com.nana.musicplayer.music.MusicCache.ensureDirs();
            String json = GSON.toJson(new Data(
                    uin, musickey, accessToken, openid, refreshToken, refreshKey,
                    encryptUin, System.currentTimeMillis()));
            if (!LocalCrypto.writePrivate(file(), json, CONTEXT)) {
                NanaMusicPlayer.LOGGER.warn("[music] failed to encrypt login data");
            }
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to save login data", e);
        }
    }

    /** 加载已保存的登录数据；不存在时返回 null。 */
    public static Data load() {
        try {
            Path file = file();
            if (!Files.isRegularFile(file)) {
                return null;
            }
            String json = LocalCrypto.readPrivate(file, CONTEXT);
            if (json == null || json.isBlank()) {
                return null;
            }
            return GSON.fromJson(json, Data.class);
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to read login data", e);
            return null;
        }
    }

    /** 移除已保存的登录数据（登录过期时调用）。 */
    public static void clear() {
        try {
            Files.deleteIfExists(file());
        } catch (Exception e) {
            NanaMusicPlayer.LOGGER.warn("[music] failed to clear login data", e);
        }
    }

    private static Path file() {
        return MusicCache.metaDir().resolve("login.json");
    }
}

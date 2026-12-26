package com.nana.musicplayer.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Locale;

/**
 * QQ 音乐 {@code zzc} 请求签名（移植自 QQMusicApi 的 {@code algorithms/sign.py}）。
 *
 * <p>算法：SHA1 → 大写 hex → 按固定索引取字符 + 20 字节 XOR → Base64 去符号 →
 * {@code "zzc" + part1 + base64 + part2} 转小写。</p>
 */
public final class ZzcSign {

    private static final int[] PART_1_INDEXES = {23, 14, 6, 36, 16, 7, 19};
    private static final int[] PART_2_INDEXES = {16, 1, 32, 12, 19, 27, 8, 5};
    private static final int[] SCRAMBLE_VALUES = {
            89, 39, 179, 150, 218, 82, 58, 252, 177, 52,
            186, 123, 120, 64, 242, 133, 143, 161, 121, 179
    };

    private ZzcSign() {
    }

    /** 计算请求签名。 */
    public static String sign(String payload) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha1.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexBuilder = new StringBuilder(40);
            for (byte b : digest) {
                hexBuilder.append(String.format("%02X", b & 0xFF));
            }
            String hex = hexBuilder.toString();

            StringBuilder part1 = new StringBuilder(PART_1_INDEXES.length);
            for (int index : PART_1_INDEXES) {
                part1.append(hex.charAt(index));
            }
            StringBuilder part2 = new StringBuilder(PART_2_INDEXES.length);
            for (int index : PART_2_INDEXES) {
                part2.append(hex.charAt(index));
            }

            byte[] part3 = new byte[20];
            for (int i = 0; i < part3.length; i++) {
                int value = Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
                part3[i] = (byte) (SCRAMBLE_VALUES[i] ^ value);
            }
            String base64 = Base64.getEncoder().encodeToString(part3)
                    .replace("\\", "")
                    .replace("/", "")
                    .replace("+", "")
                    .replace("=", "");

            return ("zzc" + part1 + base64 + part2).toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            throw new IllegalStateException("zzc_sign failed", e);
        }
    }
}

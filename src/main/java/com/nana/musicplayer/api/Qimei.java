package com.nana.musicplayer.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;

/**
 * QIMEI 获取（移植自 QQMusicApi {@code utils/qimei.py}）。
 *
 * <p>流程：RSA 加密随机 crypt_key → AES-CBC 加密设备 payload → md5 签名 →
 * POST {@code api.tencentmusic.com/tme/trpc/proxy}，解析 q16/q36。</p>
 */
public final class Qimei {

    private static final String PUBLIC_KEY_B64 =
            "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDEIxgwoutfwoJxcGQeedgP7FG9qaIuS0qzfR8gWkrkTZKM2iWHn2ajQpBRZjMSoSf6+KJGvar2ORhBfpDXyVtZCKpqLQ+FLkpncClKVIrBwv6PHyUvuCb0rIarmgDnzkfQAqVufEtR64iazGDKatvJ9y6B9NMbHddGSAUmRTCrHQIDAQAB";
    private static final String SECRET = "ZdJqM15EeO2zWc08";
    private static final String APP_KEY = "0AND0HD6FE4HY80F";
    private static final String EXTRA = "{\"appKey\":\"" + APP_KEY + "\"}";
    private static final String CHANNEL_ID = "10003505";
    private static final String PACKAGE_ID = "com.tencent.qqmusic";
    private static final String QIMEI_SIGN_KEY = "qimei_qq_androidpzAuCmaFAaFaHrdakPjLIEqKrGnSOOvH";
    /** QIMEI 设备安全字段（oz/oo）使用的固定 AES key/iv。 */
    private static final byte[] DEVICE_TOKEN_KEY = "lvcwmSYVr2Axv1gn".getBytes(StandardCharsets.UTF_8);
    private static final byte[] DEVICE_TOKEN_IV = "Zs0ntDqG2jyhKN0c".getBytes(StandardCharsets.UTF_8);

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();

    private volatile String q16 = "";
    private volatile String q36 = "";

    public String q16() {
        return q16;
    }

    public String q36() {
        return q36;
    }

    /** 获取（或复用缓存的）QIMEI；失败时保持空值，不阻塞其它请求。 */
    public synchronized void ensure(DeviceProfile device) {
        if (!q36.isEmpty()) {
            return;
        }
        try {
            fetch(device);
            if (!q36.isEmpty()) {
                com.nana.musicplayer.NanaMusicPlayer.LOGGER.info(
                        "[api] qimei ok q36={}", q36);
            } else {
                com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn(
                        "[api] qimei empty (q16={})", q16);
            }
        } catch (Exception e) {
            com.nana.musicplayer.NanaMusicPlayer.LOGGER.warn(
                    "[api] qimei failed: {}", e.toString());
        }
    }

    private void fetch(DeviceProfile device) throws Exception {
        String cryptKey = DeviceProfile.randomHex(16);
        String nonce = DeviceProfile.randomHex(16);
        long ts = System.currentTimeMillis() / 1000L;

        String key = Base64.getEncoder().encodeToString(
                rsaEncrypt(cryptKey.getBytes(StandardCharsets.UTF_8)));
        String params = Base64.getEncoder().encodeToString(
                aesEncrypt(cryptKey.getBytes(StandardCharsets.UTF_8),
                        buildPayload(device).getBytes(StandardCharsets.UTF_8)));
        String reqSign = md5(key, params, String.valueOf(ts * 1000L), nonce, SECRET, EXTRA);

        JsonObject body = new JsonObject();
        body.addProperty("app", 0);
        body.addProperty("os", 1);
        JsonObject qimeiParams = new JsonObject();
        qimeiParams.addProperty("key", key);
        qimeiParams.addProperty("params", params);
        qimeiParams.addProperty("time", String.valueOf(ts));
        qimeiParams.addProperty("nonce", nonce);
        qimeiParams.addProperty("sign", reqSign);
        qimeiParams.addProperty("extra", EXTRA);
        body.add("qimeiParams", qimeiParams);

        HttpRequest request = HttpRequest.newBuilder(URI.create("https://api.tencentmusic.com/tme/trpc/proxy"))
                .timeout(Duration.ofSeconds(20))
                // 注意：Java HttpClient 不允许手动设置 Host（restricted header），由 URI 自动生成。
                .header("method", "GetQimei")
                .header("service", "trpc.tme_datasvr.qimeiproxy.QimeiProxy")
                .header("appid", "qimei_qq_android")
                .header("sign", md5(QIMEI_SIGN_KEY, String.valueOf(ts)))
                .header("user-agent", "QQMusic")
                .header("timestamp", String.valueOf(ts))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response =
                CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new RuntimeException("QIMEI HTTP " + response.statusCode());
        }
        JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
        String dataString = root.has("data") ? root.get("data").getAsString() : "{}";
        JsonObject outer = JsonParser.parseString(dataString).getAsJsonObject();
        JsonObject data = outer.has("data") ? outer.getAsJsonObject("data") : outer;
        this.q16 = data.has("q16") ? data.get("q16").getAsString() : "";
        this.q36 = data.has("q36") ? data.get("q36").getAsString() : "";
    }

    private String buildPayload(DeviceProfile device) {
        JsonObject payload = new JsonObject();
        payload.addProperty("androidId", device.androidId);
        payload.addProperty("platformId", 1);
        payload.addProperty("appKey", APP_KEY);
        payload.addProperty("appVersion", "20.9.0.8");
        payload.addProperty("beaconIdSrc", "qimei_qq_android_" + DeviceProfile.randomHex(8));
        payload.addProperty("brand", device.brand);
        payload.addProperty("channelId", CHANNEL_ID);
        payload.addProperty("cid", "");
        payload.addProperty("imei", device.imei);
        payload.addProperty("imsi", "");
        payload.addProperty("mac", "");
        payload.addProperty("model", device.model);
        payload.addProperty("networkType", "wifi");
        payload.addProperty("oaid", "");
        payload.addProperty("osVersion", "Android " + device.osRelease + ",level " + device.sdk);
        payload.addProperty("qimei", "");
        payload.addProperty("qimei36", "");
        payload.addProperty("sdkVersion", "1.2.13.6");
        payload.addProperty("targetSdkVersion", "30");
        payload.addProperty("audit", "");
        payload.addProperty("userId", "{}");
        payload.addProperty("packageId", PACKAGE_ID);
        payload.addProperty("deviceType", "Phone");
        payload.addProperty("sdkName", "");

        JsonObject reserved = new JsonObject();
        reserved.addProperty("harmony", "0");
        reserved.addProperty("clone", "0");
        reserved.addProperty("containe", "");
        reserved.addProperty("oz", deviceToken(device.androidId));
        reserved.addProperty("oo", deviceToken(device.model));
        reserved.addProperty("kelong", "0");
        reserved.addProperty("ip", privateIp(device.androidId));
        reserved.addProperty("uptimes", "2026-01-01 00:00:00");
        reserved.addProperty("multiUser", "0");
        reserved.addProperty("bod", device.board);
        reserved.addProperty("brd", device.brand);
        reserved.addProperty("dv", device.device);
        reserved.addProperty("firstLevel", String.valueOf(device.firstApiLevel));
        reserved.addProperty("manufact", device.manufacturer);
        reserved.addProperty("name", device.product);
        reserved.addProperty("host", device.host);
        reserved.addProperty("kernel", device.procVersion);
        reserved.addProperty("pre", "0");
        reserved.addProperty("av", "20.9.0.8");
        reserved.addProperty("ch", "");
        payload.addProperty("reserved", reserved.toString());
        return payload.toString();
    }

    private static byte[] rsaEncrypt(byte[] content) throws Exception {
        byte[] der = Base64.getDecoder().decode(PUBLIC_KEY_B64);
        PublicKey publicKey = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(der));
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, publicKey);
        return cipher.doFinal(content);
    }

    private static byte[] aesEncrypt(byte[] key, byte[] content) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));
        return cipher.doFinal(content);
    }

    /** oz/oo：固定 key/iv 的 AES-CBC + Base64（移植自 calc_device_oz/oo）。 */
    private static String deviceToken(String plain) {
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(DEVICE_TOKEN_KEY, "AES"),
                    new IvParameterSpec(DEVICE_TOKEN_IV));
            return Base64.getEncoder().encodeToString(
                    cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }

    /** 根据 android_id 推导稳定的私网 IP（移植自 _private_ip_for_device）。 */
    private static String privateIp(String androidId) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5")
                    .digest(androidId.getBytes(StandardCharsets.UTF_8));
            int a = digest[0] & 0xFF;
            int b = (digest[1] & 0xFF) % 253 + 2;
            return "192.168." + a + "." + b;
        } catch (Exception e) {
            return "192.168.1.1";
        }
    }

    static String md5(String... parts) {
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            for (String part : parts) {
                md5.update(part.getBytes(StandardCharsets.UTF_8));
            }
            byte[] digest = md5.digest();
            StringBuilder sb = new StringBuilder(32);
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

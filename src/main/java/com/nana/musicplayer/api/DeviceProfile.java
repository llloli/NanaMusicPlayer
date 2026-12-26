package com.nana.musicplayer.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nana.musicplayer.music.LocalCrypto;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/**
 * 设备档案：读取/生成 {@code device.json}（移植自 QQMusicApi {@code utils/device.py}
 * 的 xiaomi 固定档案），供 QIMEI 与 comm 使用。
 */
public final class DeviceProfile {

    /** xiaomi 固定档案（与 device.py 的 _DEVICE_PROFILES["xiaomi"] 一致）。 */
    private static final String PROFILE_DISPLAY = "OS3.0.260511.1.WOCCNXM.STABLE-OS31";
    private static final String PROFILE_PRODUCT = "dada";
    private static final String PROFILE_DEVICE = "dada";
    private static final String PROFILE_BOARD = "sun";
    private static final String PROFILE_FINGERPRINT =
            "Xiaomi/dada/dada:16/BP2A.250605.031.A3/OS3.0.260511.1.WOCCNXM.STABLE-OS31:user/release-keys";
    private static final String PROFILE_VENDOR_OS = "HyperOS 3.0";
    private static final String DEVICE_CONTEXT = "device";

    private static final Random RANDOM = new Random();

    public final String model;
    public final String brand;
    public final String manufacturer;
    public final String board;
    public final String device;
    public final String product;
    public final String host;
    public final String procVersion;
    public final String imei;
    public final String macAddress;
    public final String androidId;
    public final String openUdid;
    public final String openUdid2;
    public final String osRelease;
    public final String vendorOsName;
    public final int sdk;
    public final int firstApiLevel;

    private DeviceProfile(JsonObject json) {
        this.model = str(json, "model", "NanaMod");
        this.brand = str(json, "brand", "Xiaomi");
        this.manufacturer = str(json, "manufacturer", this.brand);
        this.board = str(json, "board", PROFILE_BOARD);
        this.device = str(json, "device", PROFILE_DEVICE);
        this.product = str(json, "product", PROFILE_PRODUCT);
        this.host = str(json, "host", "");
        this.procVersion = str(json, "proc_version", "");
        this.imei = str(json, "imei", randomImei());
        this.macAddress = str(json, "mac_address", randomMac());
        this.androidId = str(json, "android_id", randomHex(16));
        this.openUdid = str(json, "open_udid", randomHex(32));
        this.openUdid2 = str(json, "open_udid2", randomHex(32));
        JsonObject version = json.has("version") && json.get("version").isJsonObject()
                ? json.getAsJsonObject("version") : new JsonObject();
        this.osRelease = str(version, "release", "16");
        this.sdk = intOf(version, "sdk", 36);
        this.firstApiLevel = intOf(json, "first_api_level", 35);
        this.vendorOsName = str(json, "vendor_os_name", PROFILE_VENDOR_OS);
    }

    /** 读取 {@code device.json}；不存在时按 xiaomi 固定档案生成（与 ensure_device 一致）。 */
    public static DeviceProfile load(Path dir) {
        JsonObject json = new JsonObject();
        Path file = dir == null ? null : dir.resolve("device.json");
        if (file != null && !Files.isRegularFile(file)) {
            // 兼容旧内置 Python 服务的设备档案位置。
            Path legacy = dir.resolve("api").resolve("data").resolve("device.json");
            if (Files.isRegularFile(legacy)) {
                file = legacy;
            }
        }
        if (file != null && Files.isRegularFile(file)) {
            try {
                String text = LocalCrypto.readPrivate(file, DEVICE_CONTEXT);
                if (text != null && !text.isBlank()) {
                    json = JsonParser.parseString(text).getAsJsonObject();
                }
            } catch (Exception ignored) {
                json = new JsonObject();
            }
        }
        if (!json.has("model")) {
            json.addProperty("display", PROFILE_DISPLAY);
            json.addProperty("product", PROFILE_PRODUCT);
            json.addProperty("device", PROFILE_DEVICE);
            json.addProperty("board", PROFILE_BOARD);
            json.addProperty("model", "NanaMod");
            json.addProperty("fingerprint", PROFILE_FINGERPRINT);
            json.addProperty("brand", "Xiaomi");
            json.addProperty("manufacturer", "Xiaomi");
            json.addProperty("host", "");
            json.addProperty("first_api_level", 35);
            JsonObject version = new JsonObject();
            version.addProperty("incremental", PROFILE_DISPLAY);
            version.addProperty("release", "16");
            version.addProperty("codename", "REL");
            version.addProperty("sdk", 36);
            json.add("version", version);
            json.addProperty("vendor_name", "Xiaomi");
            json.addProperty("vendor_os_name", PROFILE_VENDOR_OS);
            json.addProperty("imei", randomImei());
            json.addProperty("mac_address", randomMac());
            json.addProperty("android_id", randomHex(16));
            json.addProperty("open_udid", randomHex(32));
            json.addProperty("open_udid2", randomHex(32));
            try {
                if (file != null) {
                    LocalCrypto.writePrivate(file, json.toString(), DEVICE_CONTEXT);
                }
            } catch (Exception ignored) {
                // 写失败不影响本次运行
            }
        }
        return new DeviceProfile(json);
    }

    private static String str(JsonObject json, String key, String def) {
        return json != null && json.has(key) && !json.get(key).isJsonNull()
                ? json.get(key).getAsString() : def;
    }

    private static int intOf(JsonObject json, String key, int def) {
        try {
            return json != null && json.has(key) ? json.get(key).getAsInt() : def;
        } catch (Exception e) {
            return def;
        }
    }

    private static String randomImei() {
        StringBuilder sb = new StringBuilder(15);
        for (int i = 0; i < 15; i++) {
            sb.append(RANDOM.nextInt(10));
        }
        return sb.toString();
    }

    private static String randomMac() {
        StringBuilder sb = new StringBuilder("02");
        for (int i = 0; i < 5; i++) {
            sb.append(String.format(":%02X", RANDOM.nextInt(256)));
        }
        return sb.toString();
    }

    static String randomHex(int length) {
        String hex = "0123456789abcdef";
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(hex.charAt(RANDOM.nextInt(hex.length())));
        }
        return sb.toString();
    }
}

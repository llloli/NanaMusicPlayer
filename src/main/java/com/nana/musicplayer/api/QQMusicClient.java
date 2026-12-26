package com.nana.musicplayer.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Random;
import java.util.UUID;

/**
 * 直连 QQ 音乐 CGI 的轻量客户端（纯 Java，替代内置的 Python 服务）。
 *
 * <p>请求格式与 QQMusicApi 一致：POST {@code musics.fcg}（签名）或 {@code musicu.fcg}
 * （不签名），body 为 {@code {"comm": {...}, "req_0": {"module","method","param"}}}，
 * 签名时 query 带 {@code _=<ms>&sign=zzc...}。</p>
 */
public final class QQMusicClient {

    private static final String MUSIC_U = "https://u.y.qq.com/cgi-bin/musicu.fcg";
    private static final String MUSICS = "https://u.y.qq.com/cgi-bin/musics.fcg";
    /** QQMusic 20090008(android 16) —— 与 Python 版 VersionPolicy 的 Android UA 一致。 */
    private static final String USER_AGENT = "QQMusic 20090008(android 16)";

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private static final Random RANDOM = new Random();
    private static final QQMusicClient INSTANCE = new QQMusicClient();

    /** 客户端 GUID（设备档案缺失时作为 open_udid 的兜底）。 */
    private final String guid = UUID.randomUUID().toString().replace("-", "");
    private volatile String musicId = "";
    private volatile String musicKey = "";
    private volatile String sessionUid = "";
    private volatile String sessionSid = "";
    private volatile DeviceProfile device;
    private final Qimei qimei = new Qimei();

    private QQMusicClient() {
    }

    public static QQMusicClient get() {
        return INSTANCE;
    }

    /** 初始化设备档案与 QIMEI；{@code modDir} 是 {@code <gameDir>/nanamusicplayer}。
     * 设备档案同步加载（很快，保证第一次 vkey 请求就带设备字段），QIMEI 放后台。 */
    public void configure(Path modDir) {
        try {
            this.device = DeviceProfile.load(modDir);
        } catch (Exception ignored) {
            // 读不到设备时退化为无设备指纹
        }
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                DeviceProfile profile = device;
                if (profile != null) {
                    qimei.ensure(profile);
                }
            } catch (Exception ignored) {
                // 失败时退化为无 QIMEI
            }
        });
    }

    /** 登录后由上层注入凭证；传空字符串表示退出登录。 */
    public void credentials(String musicId, String musicKey) {
        this.musicId = musicId == null ? "" : musicId;
        this.musicKey = musicKey == null ? "" : musicKey;
    }

    public String musicId() {
        return musicId;
    }

    /** 设备 GUID（open_udid）；UrlGetVkey 的 guid 参数用它。 */
    public String deviceGuid() {
        DeviceProfile profile = device;
        return profile != null ? profile.openUdid : guid;
    }

    /** 从 mod 的 {@code LoginStore} 同步登录凭证（直连 CGI 的 qq/authst 与 uin）。 */
    private void syncCredentials() {
        try {
            com.nana.musicplayer.music.LoginStore.Data saved =
                    com.nana.musicplayer.music.LoginStore.load();
            if (saved == null) {
                return;
            }
            musicId = saved.uin() == null ? "" : saved.uin();
            musicKey = saved.musickey() == null ? "" : saved.musickey();
        } catch (Exception ignored) {
            // 读不到就保持当前值
        }
    }

    /** 发起一个 CGI 调用，返回响应里的 {@code req_0} 节点。 */
    public JsonObject cgi(String module, String method, JsonObject param, boolean sign) {
        return cgi(module, method, param, sign, null);
    }

    /** 同上，但允许追加/覆盖 comm 字段（登录 CGI 需要 {@code tmeLoginType} 等）。 */
    public JsonObject cgi(String module, String method, JsonObject param, boolean sign,
                          JsonObject extraComm) {
        syncCredentials();
        // QIMEI 先就绪（GetSession / vkey 的 comm 都需要它），再补 Android 会话。
        DeviceProfile profile = device;
        if (profile != null && qimei.q36().isEmpty()) {
            qimei.ensure(profile);
        }
        ensureSession();
        return rawCgi(module, method, param, sign, extraComm);
    }

    /** Android 匿名会话（GetSession → uid/sid），vkey 等接口的 comm 需要它。 */
    private synchronized void ensureSession() {
        if (!sessionSid.isEmpty()) {
            return;
        }
        try {
            JsonObject param = new JsonObject();
            param.addProperty("uid", "");
            param.addProperty("vkey", 0);
            param.addProperty("caller", 2);
            JsonObject req0 = rawCgi("music.getSession.session", "GetSession", param, false, null);
            JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
            JsonObject session = data.has("session") ? data.getAsJsonObject("session") : null;
            if (session != null) {
                sessionUid = session.has("uid") ? session.get("uid").getAsString() : "";
                sessionSid = session.has("sid") ? session.get("sid").getAsString() : "";
            }
        } catch (Exception ignored) {
            // 失败时退化为无会话（部分接口仍可用）
        }
    }

    /** 真正发请求的底层方法（不再做任何 ensure，避免递归）。 */
    private JsonObject rawCgi(String module, String method, JsonObject param, boolean sign,
                              JsonObject extraComm) {
        JsonObject req = new JsonObject();
        req.addProperty("module", module);
        req.addProperty("method", method);
        req.add("param", param == null ? new JsonObject() : param);

        JsonObject payload = new JsonObject();
        JsonObject comm = buildComm();
        if (extraComm != null) {
            for (var entry : extraComm.entrySet()) {
                comm.add(entry.getKey(), entry.getValue());
            }
        }
        payload.add("comm", comm);
        payload.add("req_0", req);

        String url = sign
                ? MUSICS + "?_=" + System.currentTimeMillis() + "&sign=" + ZzcSign.sign(payload.toString())
                : MUSIC_U;

        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("User-Agent", USER_AGENT)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response =
                    CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new RuntimeException("HTTP " + response.statusCode());
            }
            JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
            return root.has("req_0") ? root.getAsJsonObject("req_0") : root;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("QQMusic CGI failed: " + module + "." + method, e);
        }
    }

    /** 生成 general_search 需要的 searchid（移植自 {@code utils/common.py#get_searchID}）。 */
    public static String newSearchId() {
        long e = 1 + RANDOM.nextInt(20);
        long t = e * 18014398509481984L;
        long n = RANDOM.nextInt(4194305) * 4294967296L;
        long r = System.currentTimeMillis() % 86_400_000L;
        return Long.toString(t + n + r);
    }

    /** Android 平台的 comm 参数（设备/QIMEI 来自 {@link DeviceProfile} 与 {@link Qimei}）。 */
    private JsonObject buildComm() {
        JsonObject comm = new JsonObject();
        comm.addProperty("ct", "11");
        comm.addProperty("cv", "20090008");
        comm.addProperty("v", "20090008");
        comm.addProperty("chid", "10003505");
        comm.addProperty("tmeAppID", "qqmusic");
        comm.addProperty("format", "json");
        comm.addProperty("traceid", "10002_" + guid + "_" + (System.currentTimeMillis() / 1000));
        DeviceProfile profile = device;
        if (profile != null) {
            comm.addProperty("QIMEI36", qimei.q36());
            comm.addProperty("OpenUDID", profile.openUdid);
            comm.addProperty("udid", profile.openUdid);
            comm.addProperty("OpenUDID2", profile.openUdid2);
            comm.addProperty("aid", profile.androidId);
            comm.addProperty("os_ver", profile.osRelease);
            comm.addProperty("phonetype", profile.model.replace("\"", "&quot;"));
        }
        if (!sessionUid.isEmpty()) {
            comm.addProperty("uid", sessionUid);
            comm.addProperty("sid", sessionSid);
        }
        if (!musicId.isEmpty()) {
            comm.addProperty("qq", musicId);
            comm.addProperty("authst", musicKey);
        }
        return comm;
    }
}

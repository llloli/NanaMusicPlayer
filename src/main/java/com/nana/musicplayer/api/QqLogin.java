package com.nana.musicplayer.api;

import com.google.gson.JsonObject;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * QQ 扫码登录（纯 Java，移植自 QQMusicApi 的 {@code modules/login.py}）。
 *
 * <p>链路：{@code ptqrshow} 取二维码（qrsig 作为 identifier）→ {@code ptqrlogin} 轮询状态 →
 * 成功后 {@code check_sig} 拿 p_skey → {@code graph.qq.com/oauth2.0/authorize} 换 code →
 * {@code QQConnectLogin.LoginServer/QQLogin} 换 QQ 音乐 credential。</p>
 */
public final class QqLogin {

    /** 二维码轮询结果。 */
    public enum Event { DONE, SCAN, CONF, TIMEOUT, REFUSE, ERROR }

    /** 二维码图片（data URL）与 identifier（qrsig）。 */
    public record Qr(String dataUrl, String identifier) {
    }

    /** 一次轮询：{@code DONE} 时 credential 非空。 */
    public record Poll(Event event, JsonObject credential) {
    }

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36";
    private static final String LOGIN_REFERER = "https://xui.ptlogin2.qq.com/";
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(12))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private static final Pattern STATUS = Pattern.compile("ptuiCB\\((.*?)\\)", Pattern.DOTALL);
    private static final Pattern ARG = Pattern.compile("'((?:\\\\.|[^'])*)'");
    private static final Pattern CODE = Pattern.compile("(?<=code=)(.+?)(?=&)");
    private static final Pattern UIN = Pattern.compile("(?:\\?|&)uin=(.+?)&service");
    private static final Pattern SIGX = Pattern.compile("(?:\\?|&)ptsigx=(.+?)&s_url");

    private QqLogin() {
    }

    /** 获取 QQ 授权二维码。 */
    public static Qr qr() throws Exception {
        String url = "https://ssl.ptlogin2.qq.com/ptqrshow"
                + "?appid=716027609&e=2&l=M&s=3&d=72&v=4"
                + "&t=" + Math.random() + "&daid=383&pt_3rd_aid=100497308";
        HttpResponse<byte[]> response = CLIENT.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", UA)
                .header("Referer", LOGIN_REFERER)
                .GET()
                .build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("获取二维码失败 (HTTP " + response.statusCode() + ")");
        }
        String qrsig = cookieValue(response.headers().allValues("set-cookie"), "qrsig");
        if (qrsig == null || qrsig.isBlank()) {
            throw new IllegalStateException("二维码响应缺少 qrsig");
        }
        String base64 = Base64.getEncoder().encodeToString(response.body());
        return new Qr("data:image/png;base64," + base64, qrsig);
    }

    /** 轮询二维码状态；扫码确认成功后完成整套鉴权并返回 credential。 */
    public static Poll poll(String qrsig) throws Exception {
        String url = "https://ssl.ptlogin2.qq.com/ptqrlogin"
                + "?u1=" + encode("https://graph.qq.com/oauth2.0/login_jump")
                + "&ptqrtoken=" + hash33(qrsig, 0)
                + "&ptredirect=0&h=1&t=1&g=1&from_ui=1&ptlang=2052"
                + "&action=0-0-" + System.currentTimeMillis()
                + "&js_ver=20102616&js_type=1&pt_uistyle=40"
                + "&aid=716027609&daid=383&pt_3rd_aid=100497308&has_onekey=1";
        HttpResponse<String> response = CLIENT.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(25))
                .header("User-Agent", UA)
                .header("Referer", LOGIN_REFERER)
                .header("Cookie", "qrsig=" + qrsig)
                .GET()
                .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        Matcher status = STATUS.matcher(response.body());
        if (!status.find()) {
            throw new IllegalStateException("无法解析二维码状态");
        }
        List<String> args = new ArrayList<>();
        Matcher arg = ARG.matcher(status.group(1));
        while (arg.find()) {
            args.add(arg.group(1));
        }
        if (args.isEmpty()) {
            throw new IllegalStateException("二维码状态为空");
        }
        int code;
        try {
            code = Integer.parseInt(args.get(0).trim());
        } catch (NumberFormatException error) {
            throw new IllegalStateException("二维码状态码无效: " + args.get(0));
        }
        switch (code) {
            case 66 -> {
                return new Poll(Event.SCAN, null);
            }
            case 67 -> {
                return new Poll(Event.CONF, null);
            }
            case 65 -> {
                return new Poll(Event.TIMEOUT, null);
            }
            case 68 -> {
                return new Poll(Event.REFUSE, null);
            }
            case 0 -> {
                if (args.size() < 3) {
                    throw new IllegalStateException("登录凭据缺少参数");
                }
                String redirect = args.get(2);
                String uin = find(UIN, redirect);
                String sigx = find(SIGX, redirect);
                if (uin == null || sigx == null) {
                    throw new IllegalStateException("无法解析 uin/ptsigx");
                }
                Map<String, String> cookies = cookieMap(response.headers().allValues("set-cookie"));
                JsonObject credential = authorize(uin, sigx, cookies);
                return new Poll(Event.DONE, credential);
            }
            default -> {
                return new Poll(Event.ERROR, null);
            }
        }
    }

    /** 鉴权流程：check_sig → authorize → QQLogin。 */
    private static JsonObject authorize(String uin, String sigx, Map<String, String> baseCookies)
            throws Exception {
        String url = "https://ssl.ptlogin2.graph.qq.com/check_sig"
                + "?uin=" + encode(uin)
                + "&pttype=1&service=ptqrlogin&nodirect=0"
                + "&ptsigx=" + encode(sigx)
                + "&s_url=" + encode("https://graph.qq.com/oauth2.0/login_jump")
                + "&ptlang=2052&ptredirect=100&aid=716027609&daid=383"
                + "&j_later=0&low_login_hour=0&regmaster=0&pt_login_type=3"
                + "&pt_aid=0&pt_aaid=16&pt_light=0&pt_3rd_aid=100497308";
        HttpResponse<String> check = CLIENT.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", UA)
                .header("Referer", LOGIN_REFERER)
                .header("Cookie", cookieHeader(baseCookies))
                .GET()
                .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        Map<String, String> cookies = new HashMap<>(baseCookies);
        cookies.putAll(cookieMap(check.headers().allValues("set-cookie")));
        String pSkey = cookies.get("p_skey");
        if (pSkey == null || pSkey.isBlank()) {
            // 当前实现只从 check_sig 的 Set-Cookie 中读取 p_skey；拿不到就直接失败，不再跟随重定向。
            throw new IllegalStateException("获取 p_skey 失败 (check_sig HTTP " + check.statusCode() + ")");
        }

        String form = "response_type=code&client_id=100497308"
                + "&redirect_uri=" + encode("https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https://y.qq.com/")
                + "&scope=" + encode("get_user_info,get_app_friends")
                + "&state=state&switch=&from_ptlogin=1&src=1&update_auth=1"
                + "&openapi=1010_1030&g_tk=" + hash33(pSkey, 5381)
                + "&auth_time=" + System.currentTimeMillis()
                + "&ui=" + UUID.randomUUID();
        HttpResponse<String> authorize = CLIENT.send(HttpRequest.newBuilder(
                        URI.create("https://graph.qq.com/oauth2.0/authorize"))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", UA)
                .header("Referer", LOGIN_REFERER)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Cookie", cookieHeader(cookies))
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        String location = authorize.headers().firstValue("Location").orElse("");
        String code = find(CODE, location);
        if (code == null) {
            code = find(CODE, authorize.body());
        }
        if (code == null) {
            throw new IllegalStateException("获取 code 失败 (authorize HTTP "
                    + authorize.statusCode() + ")");
        }

        JsonObject param = new JsonObject();
        param.addProperty("code", code);
        JsonObject extra = new JsonObject();
        extra.addProperty("tmeLoginType", 2);
        JsonObject req0 = QQMusicClient.get().cgi(
                "QQConnectLogin.LoginServer", "QQLogin", param, false, extra);
        JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
        if (data == null || !data.has("musickey") || data.get("musickey").getAsString().isBlank()) {
            throw new IllegalStateException(message(req0, "登录失败"));
        }
        return data;
    }

    /** 用 refresh_token 续期，返回新的 credential。 */
    public static JsonObject refresh(String uin, String musickey, String openid,
                                     String accessToken, String refreshToken, String refreshKey)
            throws Exception {
        JsonObject param = new JsonObject();
        param.addProperty("openid", nullToEmpty(openid));
        param.addProperty("access_token", nullToEmpty(accessToken));
        param.addProperty("refresh_token", nullToEmpty(refreshToken));
        param.addProperty("expired_in", 0);
        param.addProperty("str_musicid", nullToEmpty(uin));
        try {
            param.addProperty("musicid", Long.parseLong(uin));
        } catch (Exception ignored) {
            param.addProperty("musicid", nullToEmpty(uin));
        }
        param.addProperty("musickey", nullToEmpty(musickey));
        param.addProperty("unionid", "");
        param.addProperty("refresh_key", nullToEmpty(refreshKey));
        param.addProperty("loginMode", 2);
        JsonObject extra = new JsonObject();
        extra.addProperty("tmeLoginType", 1);
        JsonObject req0 = QQMusicClient.get().cgi(
                "music.login.LoginServer", "Login", param, false, extra);
        JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : req0;
        if (data == null || !data.has("musickey") || data.get("musickey").getAsString().isBlank()) {
            throw new IllegalStateException(message(req0, "刷新登录失败"));
        }
        return data;
    }

    /** 当前凭证是否仍然有效（GetLoginUserInfo 业务码为 0）。 */
    public static boolean checkValid() throws Exception {
        JsonObject extra = new JsonObject();
        extra.addProperty("tmeLoginType", 1);
        JsonObject req0 = QQMusicClient.get().cgi(
                "music.UserInfo.userInfoServer", "GetLoginUserInfo", new JsonObject(), false, extra);
        int reqCode = req0.has("code") ? req0.get("code").getAsInt() : 0;
        JsonObject data = req0.has("data") ? req0.getAsJsonObject("data") : null;
        int dataCode = data != null && data.has("code") ? data.get("code").getAsInt() : 0;
        return reqCode == 0 && dataCode == 0;
    }

    /** Hash33（ptqrtoken / g_tk 共用，移植自 Python 版）。 */
    static long hash33(String value, long seed) {
        long hash = seed;
        for (int i = 0; i < value.length(); i++) {
            hash = (hash << 5) + hash + value.charAt(i);
        }
        return 2147483647L & hash;
    }

    private static String message(JsonObject req0, String fallback) {
        String msg = req0.has("msg") ? req0.get("msg").getAsString() : "";
        return msg.isBlank() ? fallback : msg;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String find(Pattern pattern, String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String cookieValue(Collection<String> headers, String name) {
        Map<String, String> map = cookieMap(headers);
        return map.get(name);
    }

    /**
     * 解析 Set-Cookie 响应头。这里经常出现不同域名返回同名 cookie（ETK / p_skey）的情况：
     * 保留 Domain 最具体（最长）的值。
     */
    private static Map<String, String> cookieMap(Collection<String> headers) {
        Map<String, String> values = new HashMap<>();
        Map<String, Integer> domains = new HashMap<>();
        for (String header : headers) {
            String[] parts = header.split(";");
            String pair = parts[0];
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = pair.substring(0, eq).trim();
            String value = pair.substring(eq + 1).trim();
            int domainLength = 0;
            for (int i = 1; i < parts.length; i++) {
                String attr = parts[i].trim();
                if (attr.toLowerCase(Locale.ROOT).startsWith("domain=")) {
                    domainLength = attr.substring("domain=".length()).length();
                }
            }
            Integer previous = domains.get(name);
            if (previous == null || domainLength >= previous) {
                values.put(name, value);
                domains.put(name, domainLength);
            }
        }
        return values;
    }

    private static String cookieHeader(Map<String, String> cookies) {
        StringBuilder builder = new StringBuilder();
        for (var entry : cookies.entrySet()) {
            if (builder.length() > 0) {
                builder.append("; ");
            }
            builder.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return builder.toString();
    }
}

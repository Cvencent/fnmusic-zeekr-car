package com.cvencent.fnmusic.zeekr.car.fnos;

import com.cvencent.fnmusic.zeekr.car.config.ConnectionConfig;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 飞牛 fnOS 音乐服务 HTTP 客户端（非官方 API，全部网络调用收敛在本文件）。
 * 所有方法均为同步阻塞调用，须在后台线程执行。
 */
public final class FnApi {
    public static final class FnException extends Exception {
        public final int code;

        public FnException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final long LOGIN_BACKOFF_MS = 8000L;
    private static long lastLoginAttemptMs = 0L;

    private final ConnectionConfig config;
    private final OkHttpClient client;

    public FnApi(ConnectionConfig config) {
        this.config = config;
        this.client = new OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();
    }

    public String baseUrl() {
        return config.getBaseUrl();
    }

    public String token() {
        return config.getToken();
    }

    public String streamUrl(String guid) {
        return config.getBaseUrl() + "/music/api/v1/track/stream?guid=" + encode(guid);
    }

    public String coverUrl(String coverId) {
        if (coverId == null || coverId.isEmpty()) return "";
        return config.getBaseUrl() + "/music/api/v1/static/cover?coverId=" + encode(coverId) + "&size=320";
    }

    /** 登录并缓存 userToken；失败时做退避，避免触发官方 120001 前置拒绝。 */
    public synchronized void login() throws FnException {
        long now = System.currentTimeMillis();
        if (now - lastLoginAttemptMs < LOGIN_BACKOFF_MS && !config.getToken().isEmpty()) {
            return;
        }
        lastLoginAttemptMs = now;
        try {
            JSONObject body = new JSONObject();
            body.put("username", config.getUsername());
            body.put("password", sha256Hex(config.getPassword()));
            body.put("deviceId", config.getDeviceId());
            JSONObject resp = request("POST", "/user/password-login", null, body.toString(), false, false);
            JSONObject data = resp.optJSONObject("data");
            String userToken = data == null ? "" : data.optString("userToken", "");
            if (userToken.isEmpty()) {
                throw new FnException(resp.optInt("code", -1), "登录未返回 userToken");
            }
            config.setToken(userToken);
        } catch (FnException e) {
            throw e;
        } catch (Exception e) {
            throw new FnException(-1, "连接 NAS 失败: " + e.getMessage());
        }
    }

    public boolean ensureLogin() {
        if (!config.isConfigured()) return false;
        if (!config.getToken().isEmpty()) return true;
        try {
            login();
            return true;
        } catch (FnException ignored) {
            return false;
        }
    }

    public List<Track> listAllTracks(int page, int size) throws Exception {
        JSONObject params = new JSONObject().put("page", page).put("size", size).put("sort", "createdAt,desc");
        return parseTracks(request("GET", "/track/list", params, null, true, true).optJSONObject("data"));
    }

    public List<Track> listFavorites(int page, int size) throws Exception {
        JSONObject params = new JSONObject().put("page", page).put("size", size).put("sort", "createdAt,desc");
        return parseTracks(request("GET", "/favorite-track/list", params, null, true, true).optJSONObject("data"));
    }

    public List<Track> listRecent(int page, int size) throws Exception {
        JSONObject params = new JSONObject().put("page", page).put("size", size);
        return parseTracks(request("GET", "/play-history/list", params, null, true, true).optJSONObject("data"));
    }

    public List<JSONObject> listPlaylists(int page, int size) throws Exception {
        JSONObject params = new JSONObject().put("page", page).put("size", size);
        JSONArray arr = request("GET", "/playlist/list", params, null, true, true)
                .optJSONObject("data").optJSONArray("list");
        return toObjects(arr);
    }

    public List<Track> searchTracks(String query, int page, int size) throws Exception {
        if (query == null || query.trim().isEmpty()) return Collections.emptyList();
        JSONObject params = new JSONObject().put("q", query.trim()).put("page", page).put("size", size);
        return parseTracks(request("GET", "/search/track", params, null, true, true).optJSONObject("data"));
    }

    /** 歌词：取 preferred 对应 LRC，否则取第一条含时间轴的歌词。 */
    public String lyricText(String trackGuid) throws Exception {
        JSONObject params = new JSONObject().put("trackGUID", trackGuid);
        JSONObject data = request("GET", "/lyric/list", params, null, true, true).optJSONObject("data");
        if (data == null) return "";
        JSONArray list = data.optJSONArray("list");
        String preferred = data.optString("preferred", "");
        String fallback = "";
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                String content = item.optString("content", "");
                if (content.isEmpty()) continue;
                if (!preferred.isEmpty() && preferred.equals(item.optString("guid", ""))) {
                    return content;
                }
                if (fallback.isEmpty() && (item.optBoolean("isLRC", false) || content.contains("["))) {
                    fallback = content;
                }
                if (fallback.isEmpty()) fallback = content;
            }
        }
        return fallback;
    }

    /** 下载封面原始字节，用于本地缓存与 OemArtworkProvider 供车机媒体中心加载。 */
    public byte[] coverBytes(String coverId) throws Exception {
        String u = coverUrl(coverId);
        if (u.isEmpty()) return null;
        Request req = new Request.Builder()
                .url(u)
                .header("Cookie", "music-token=" + config.getToken())
                .build();
        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful()) return null;
            ResponseBody body = resp.body();
            return body == null ? null : body.bytes();
        }
    }

    private JSONObject request(String method, String path, JSONObject query, String jsonBody,
                               boolean auth, boolean retryOn401) throws Exception {
        HttpUrl.Builder ub = HttpUrl.parse(config.getBaseUrl() + "/music/api/v1" + path).newBuilder();
        if (query != null) {
            java.util.Iterator<String> it = query.keys();
            while (it.hasNext()) {
                String key = it.next();
                Object v = query.opt(key);
                if (v != null && !JSONObject.NULL.equals(v)) {
                    ub.addQueryParameter(key, String.valueOf(v));
                }
            }
        }
        Request.Builder rb = new Request.Builder().url(ub.build());
        if (auth && !config.getToken().isEmpty()) {
            rb.header("Cookie", "music-token=" + config.getToken());
        }
        if ("POST".equals(method) || jsonBody != null) {
            rb.method("POST", RequestBody.create(jsonBody == null ? "{}" : jsonBody, JSON));
        } else {
            rb.get();
        }
        JSONObject parsed;
        try (Response resp = client.newCall(rb.build()).execute()) {
            if (resp.code() == 401 && retryOn401) {
                config.setToken("");
                login();
                return request(method, path, query, jsonBody, auth, false);
            }
            ResponseBody body = resp.body();
            String text = body == null ? "" : body.string();
            if (text.trim().startsWith("<")) {
                throw new FnException(resp.code(), "NAS 返回了 HTML（路径或登录态错误）");
            }
            parsed = new JSONObject(text);
        } catch (FnException e) {
            throw e;
        }
        int code = parsed.optInt("code", -1);
        if (code != 0) {
            throw new FnException(code, parsed.optString("msg", "NAS 返回错误 " + code));
        }
        return parsed;
    }

    private static List<Track> parseTracks(JSONObject data) {
        List<Track> out = new ArrayList<>();
        if (data == null) return out;
        JSONArray arr = data.optJSONArray("list");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            Track t = Track.fromJson(arr.optJSONObject(i));
            if (t != null && !t.guid.isEmpty()) out.add(t);
        }
        return out;
    }

    private static List<JSONObject> toObjects(JSONArray arr) {
        List<JSONObject> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) out.add(o);
        }
        return out;
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String encode(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}

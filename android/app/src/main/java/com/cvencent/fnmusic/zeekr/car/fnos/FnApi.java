package com.cvencent.fnmusic.zeekr.car.fnos;

import android.os.SystemClock;
import com.cvencent.fnmusic.zeekr.car.config.ConnectionConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Synchronous API. Call from workers only. Authentication is explicit and never retried. */
public final class FnApi {
  private static final String API = "/music/api/v1";
  private static final OkHttpClient HTTP =
      new OkHttpClient.Builder()
          .connectTimeout(6, TimeUnit.SECONDS)
          .readTimeout(15, TimeUnit.SECONDS)
          .callTimeout(24, TimeUnit.SECONDS)
          .followRedirects(false)
          .connectionPool(new ConnectionPool(2, 8, TimeUnit.SECONDS))
          .retryOnConnectionFailure(true)
          .build();
  private static final OkHttpClient LOGIN =
      HTTP.newBuilder()
          .connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS))
          .retryOnConnectionFailure(false)
          .build();
  private static long nextLogin;
  private final ConnectionConfig config;

  public FnApi(ConnectionConfig c) {
    config = c;
  }

  public static String reason(Exception e) {
    if (e instanceof java.net.SocketTimeoutException) return "连接超时，确认车机可以访问 NAS";
    if (e instanceof javax.net.ssl.SSLException) return "HTTPS 证书校验失败，请检查域名和证书";
    if (e instanceof java.net.UnknownHostException
        || e instanceof java.net.ConnectException
        || e instanceof java.net.NoRouteToHostException) return "连不上 NAS，检查车机网络、地址和端口";
    if (e instanceof org.json.JSONException) return "响应不是飞牛音乐数据，请检查服务器地址";
    if ((e instanceof IOException || e instanceof IllegalArgumentException)
        && e.getMessage() != null
        && e.getMessage().matches("^(?:飞牛|请|未|未知|登录|无效|认证|外网|响应).{0,100}$"))
      return e.getMessage();
    return "请求失败，请检查网络和服务器设置（" + e.getClass().getSimpleName() + "）";
  }

  private static JSONObject read(Request request) throws Exception {
    OkHttpClient client = request.method().equals("GET") ? HTTP : LOGIN;
    try (Response response = client.newCall(request).execute()) {
      if (response.code() == 401 || response.code() == 403)
        throw new IOException("认证失效或没有权限，请重新登录");
      if (!response.isSuccessful() || response.body() == null)
        throw new IOException("飞牛请求失败 HTTP " + response.code());
      JSONObject root = new JSONObject(response.body().string());
      int code = root.optInt("code", -1);
      if (code != 0)
        throw new IOException(code == 120001 ? "飞牛拒绝登录（120001），请先核对音乐账号，避免连续重试" : "飞牛返回错误 " + code);
      JSONObject data = root.optJSONObject("data");
      if (data == null) throw new IOException("飞牛响应缺少 data，请检查服务版本");
      return data;
    }
  }

  public void login(String raw, String user, String password) throws Exception {
    String base = ConnectionConfig.normalize(raw);
    if (user.isEmpty() || password.isEmpty()) throw new IOException("请填写音乐账号和密码");
    synchronized (FnApi.class) {
      long now = SystemClock.elapsedRealtime();
      if (now < nextLogin)
        throw new IOException("请在 " + ((nextLogin - now + 999) / 1000) + " 秒后手动重试");
      nextLogin = now + 8000;
    }
    JSONObject body =
        new JSONObject()
            .put("username", user)
            .put("password", sha256Hex(password))
            .put("deviceId", config.getDeviceId());
    JSONObject data =
        read(
            new Request.Builder()
                .url(base + API + "/user/password-login")
                .post(
                    RequestBody.create(
                        body.toString(), MediaType.get("application/json; charset=utf-8")))
                .build());
    String token = data.optString("userToken", "");
    if (token.isEmpty() || "null".equals(token)) throw new IOException("登录结果缺少会话，请检查飞牛音乐版本");
    config.save(base, user, token);
  }

  public Request authenticated(String endpoint, String... args) throws IOException {
    synchronized (ConnectionConfig.class) {
      String token = config.getToken();
      if (token.isEmpty()) throw new IOException("请先登录飞牛音乐");
      HttpUrl.Builder url = HttpUrl.get(config.getBaseUrl() + API + endpoint).newBuilder();
      for (int i = 0; i < args.length; i += 2) url.addQueryParameter(args[i], args[i + 1]);
      return new Request.Builder()
          .url(url.build())
          .header("Cookie", "music-token=" + token)
          .build();
    }
  }

  public List<Track> browse(String category, int page, int size) throws Exception {
    String path, sort = null, key = null, value = null;
    if (category.equals("favorites")) {
      path = "/favorite-track/list";
      sort = "favoriteAt,desc";
    } else if (category.equals("recent")) path = "/play-history/list";
    else if (category.equals("playlists")) path = "/playlist/list";
    else if (category.startsWith("playlist:")) {
      path = "/track/playlist-detail/list";
      key = "playlistGUID";
      value = category.substring(9);
      sort = "trackAddedAt,desc";
    } else if (category.startsWith("search:")) {
      path = "/search/track";
      key = "q";
      value = category.substring(7).trim();
      if (value.isEmpty()) return Collections.emptyList();
    } else if (category.equals("all")) {
      path = "/track/list";
      sort = "createdAt,desc";
    } else throw new IOException("未知曲库分类");
    List<String> params =
        new ArrayList<>(Arrays.asList("page", String.valueOf(page), "size", String.valueOf(size)));
    if (sort != null) Collections.addAll(params, "sort", sort);
    if (key != null) Collections.addAll(params, key, value);
    JSONObject data = read(authenticated(path, params.toArray(new String[0])));
    JSONArray rows = data.optJSONArray("list");
    if (rows == null) {
      if (data.has("list") && data.isNull("list")) return Collections.emptyList();
      throw new IOException("未识别的列表格式，请检查飞牛音乐版本");
    }
    List<Track> out = new ArrayList<>();
    for (int i = 0; i < rows.length(); i++) {
      JSONObject item = rows.optJSONObject(i);
      if (item == null) continue;
      JSONObject nested = item.optJSONObject("track");
      Track track = Track.fromJson(nested == null ? item : nested);
      if (track != null && !track.guid.isEmpty()) out.add(track);
    }
    return out;
  }

  public String lyricText(String guid) throws Exception {
    JSONObject info = read(authenticated("/lyric/list", "trackGUID", guid));
    JSONArray rows = info.optJSONArray("list");
    String preferred = info.optString("preferred", ""), candidate = "";
    int best = 0;
    for (int i = 0; rows != null && i < rows.length(); i++) {
      JSONObject row = rows.optJSONObject(i);
      if (row == null) continue;
      String text = row.optString("content", "");
      if (text.isEmpty() || text.length() > 100000) continue;
      int rank = LrcParser.parse(text).isEmpty() ? 1 : 3;
      if (!preferred.isEmpty() && preferred.equals(row.optString("guid"))) rank++;
      if (rank > best) {
        candidate = text;
        best = rank;
      }
    }
    return candidate;
  }

  public byte[] coverBytes(String id) throws Exception {
    try (Response r =
        HTTP.newCall(authenticated("/static/cover", "coverId", id, "size", "320")).execute()) {
      if (!r.isSuccessful()
          || r.body() == null
          || !r.header("Content-Type", "").startsWith("image/")) return null;
      int limit = 4 * 1024 * 1024;
      if (r.body().contentLength() > limit || r.body().source().request(limit + 1L)) return null;
      return r.body().bytes();
    }
  }

  public static String sha256Hex(String value) {
    try {
      StringBuilder hex = new StringBuilder();
      for (byte b :
          MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)))
        hex.append(String.format(Locale.ROOT, "%02x", b & 255));
      return hex.toString();
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}

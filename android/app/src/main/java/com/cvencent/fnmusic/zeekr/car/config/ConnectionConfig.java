package com.cvencent.fnmusic.zeekr.car.config;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.UUID;

/**
 * 飞牛 NAS 连接配置。凭据仅保存在车机本地 SharedPreferences，不上传到任何第三方。
 */
public final class ConnectionConfig {
    private static final String PREF = "fnmusic_zeekr_config";

    private final SharedPreferences prefs;

    public ConnectionConfig(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public String getBaseUrl() {
        return normalize(prefs.getString("base_url", ""));
    }

    public void setBaseUrl(String baseUrl) {
        prefs.edit().putString("base_url", normalize(baseUrl)).apply();
    }

    public String getUsername() {
        return prefs.getString("username", "");
    }

    public void setUsername(String username) {
        prefs.edit().putString("username", username == null ? "" : username.trim()).apply();
    }

    public String getPassword() {
        return prefs.getString("password", "");
    }

    public void setPassword(String password) {
        prefs.edit().putString("password", password == null ? "" : password).apply();
    }

    public boolean isRelay() {
        return prefs.getBoolean("relay", false);
    }

    public void setRelay(boolean relay) {
        prefs.edit().putBoolean("relay", relay).apply();
    }

    public String getToken() {
        return prefs.getString("token", "");
    }

    public void setToken(String token) {
        prefs.edit().putString("token", token == null ? "" : token).apply();
    }

    public String getDeviceId() {
        String id = prefs.getString("device_id", "");
        if (id.isEmpty()) {
            id = "zeekr-car-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            prefs.edit().putString("device_id", id).apply();
        }
        return id;
    }

    public boolean isConfigured() {
        return !getBaseUrl().isEmpty() && !getUsername().isEmpty() && !getPassword().isEmpty();
    }

    public static String normalize(String url) {
        String u = url == null ? "" : url.trim();
        u = u.replaceAll("/music/api/v1/?$", "");
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }
}

package com.cvencent.fnmusic.zeekr.car.config;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import okhttp3.HttpUrl;

/** Keep only the server, account and device-bound encrypted session. Never persist a password. */
public final class ConnectionConfig {
  private static final String ALIAS = "fnmusic-session-v2";
  private final SharedPreferences prefs;
  private static volatile String cached, sealed;

  public ConnectionConfig(Context context) {
    prefs = context.getSharedPreferences("fnmusic_zeekr_config", Context.MODE_PRIVATE);
    if (prefs.contains("password") || prefs.contains("token")) {
      prefs.edit().remove("password").remove("token").remove("relay").apply();
    }
  }

  public String getBaseUrl() {
    return prefs.getString("base_url", "");
  }

  public String getUsername() {
    return prefs.getString("username", "");
  }

  public boolean isConfigured() {
    return !getBaseUrl().isEmpty() && !prefs.getString("session", "").isEmpty();
  }

  public synchronized String getDeviceId() {
    String id = prefs.getString("device_id", "");
    if (id.isEmpty()) {
      id = "fn-car-" + UUID.randomUUID();
      prefs.edit().putString("device_id", id).apply();
    }
    return id;
  }

  public static String normalize(String raw) {
    String value = raw.trim().replaceAll("/+$", "").replaceFirst("/music(?:/api/v1)?$", "");
    if (!value.contains("://")) value = "https://" + value;
    HttpUrl url = HttpUrl.parse(value);
    if (url == null
        || !url.username().isEmpty()
        || !url.password().isEmpty()
        || url.query() != null
        || url.fragment() != null) throw new IllegalArgumentException("请使用 NAS 根地址，去掉账号、查询参数和网页片段");
    if (!url.isHttps()
        && !url.host()
            .matches(
                "(192\\.168|10|172\\.(1[6-9]|2[0-9]|3[01])|127)\\.[0-9.]+|localhost|[a-zA-Z0-9.-]+\\.local"))
      throw new IllegalArgumentException("外网请使用具备可信证书的 HTTPS 地址");
    return url.toString().replaceAll("/+$", "");
  }

  private static SecretKey key() throws Exception {
    KeyStore store = KeyStore.getInstance("AndroidKeyStore");
    store.load(null);
    if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
    KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
    gen.init(
        new KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
    return gen.generateKey();
  }

  public void save(String url, String user, String token) throws Exception {
    synchronized (ConnectionConfig.class) {
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key());
      cipher.updateAAD((url + "\n" + user).getBytes(StandardCharsets.UTF_8));
      String blob =
          Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)
              + "."
              + Base64.encodeToString(
                  cipher.doFinal(token.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
      prefs
          .edit()
          .putString("base_url", url)
          .putString("username", user)
          .putString("session", blob)
          .apply();
      cached = token;
      sealed = blob;
    }
  }

  public String getToken() {
    synchronized (ConnectionConfig.class) {
      String blob = prefs.getString("session", "");
      if (blob.isEmpty()) return "";
      if (blob.equals(sealed)) return cached;
      try {
        String[] parts = blob.split("\\.");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(),
            new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        cipher.updateAAD((getBaseUrl() + "\n" + getUsername()).getBytes(StandardCharsets.UTF_8));
        cached =
            new String(
                cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        sealed = blob;
        return cached;
      } catch (Exception ignored) {
        logout();
        return "";
      }
    }
  }

  public void logout() {
    synchronized (ConnectionConfig.class) {
      cached = sealed = null;
      prefs.edit().remove("session").apply();
    }
  }
}

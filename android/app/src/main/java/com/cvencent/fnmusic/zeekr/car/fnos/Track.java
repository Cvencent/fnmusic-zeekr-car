package com.cvencent.fnmusic.zeekr.car.fnos;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 飞牛音乐曲目模型。兼容 /search/track、/favorite-track/list、/play-history/list 的字段差异。
 */
public final class Track {
    public String guid = "";
    public String title = "";
    public String artist = "";
    public String album = "";
    public String coverId = "";
    public String coverUrl = "";
    public String format = "";
    public long durationMs = 0;
    public long size = 0;
    public boolean isFavorite = false;
    public boolean hasLyric = false;

    public static Track fromJson(JSONObject o) {
        if (o == null) {
            return null;
        }
        Track t = new Track();
        t.guid = optStr(o, "guid", optStr(o, "id", ""));
        t.title = optStr(o, "title", optStr(o, "name", ""));
        JSONArray artists = o.optJSONArray("artists");
        if (artists != null && artists.length() > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < artists.length(); i++) {
                JSONObject a = artists.optJSONObject(i);
                if (a != null) {
                    String n = optStr(a, "name", "");
                    if (!n.isEmpty()) {
                        if (sb.length() > 0) sb.append(" / ");
                        sb.append(n);
                    }
                }
            }
            t.artist = sb.toString();
        }
        if (t.artist.isEmpty()) {
            t.artist = optStr(o, "artist", "未知歌手");
        }
        JSONObject alb = o.optJSONObject("album");
        if (alb != null) {
            t.album = optStr(alb, "name", "");
            if (t.coverId.isEmpty()) {
                t.coverId = optStr(alb, "coverId", "");
            }
        }
        if (t.album.isEmpty()) {
            t.album = optStr(o, "albumName", "");
        }
        t.coverId = optStr(o, "coverId", t.coverId);
        t.coverUrl = optStr(o, "coverUrl", optStr(o, "cover_url", optStr(o, "coverURL", "")));
        t.durationMs = optLong(o, "duration", optLong(o, "duration_ms", optLong(o, "durationMs", 0)));
        t.size = optLong(o, "size", optLong(o, "file_size", 0));
        JSONObject spec = o.optJSONObject("audioSpec");
        if (spec != null) {
            t.format = optStr(spec, "format", t.format);
            if (t.size == 0) t.size = optLong(spec, "size", 0);
            if (t.durationMs == 0) t.durationMs = optLong(spec, "duration", 0);
        }
        if (t.format.isEmpty()) {
            t.format = optStr(o, "format", optStr(o, "ext", ""));
        }
        t.isFavorite = o.optBoolean("isFavorite", false);
        t.hasLyric = o.optBoolean("hasLyric", false);
        return t;
    }

    private static String optStr(JSONObject o, String key, String fallback) {
        String v = o.optString(key, "");
        return v == null || v.isEmpty() || "null".equals(v) ? fallback : v;
    }

    private static long optLong(JSONObject o, String key, long fallback) {
        try {
            Object v = o.opt(key);
            if (v == null) return fallback;
            if (v instanceof Number) return ((Number) v).longValue();
            String s = String.valueOf(v).trim();
            return s.isEmpty() ? fallback : (long) Double.parseDouble(s);
        } catch (Exception ignored) {
            return fallback;
        }
    }
}

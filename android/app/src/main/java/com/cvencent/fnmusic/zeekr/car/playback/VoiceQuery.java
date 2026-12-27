package com.cvencent.fnmusic.zeekr.car.playback;

import android.os.Bundle;
import com.cvencent.fnmusic.zeekr.car.fnos.Track;
import java.util.*;
import java.util.regex.*;

/** Preserve structured title/artist fields. Never substitute an unrelated first search hit. */
final class VoiceQuery {
  private static final Pattern BY = Pattern.compile("^(.{2,32}?)(?:演唱的|唱的|的|\\s+)(.{1,80})$");
  final String query, title, artist, album;
  final long ticket;
  private final boolean inferred;

  VoiceQuery(String words, Bundle fields) {
    this.ticket =
        fields == null
            ? 0
            : fields.getLong(com.cvencent.fnmusic.zeekr.car.media.CarMediaLink.REQUEST, 0);
    String t = field(fields, "android.intent.extra.title"),
        a = field(fields, "android.intent.extra.artist");
    album = field(fields, "android.intent.extra.album");
    String input = words == null ? "" : words.trim();
    if (input.isEmpty()) input = field(fields, android.app.SearchManager.USER_QUERY);
    if (input.isEmpty()) input = field(fields, "android.intent.extra.user_query");
    if (input.isEmpty()) input = field(fields, "query");
    input =
        input
            .replaceFirst("^(?:请|帮我)?(?:用|打开)?飞牛音乐[，,\\s]*", "")
            .replaceFirst("^(?:请|帮我)?(?:播放一首|播放|放一首|来一首|搜一下|搜索|我想听|点播)", "")
            .trim();
    query = input;
    inferred = t.isEmpty() && a.isEmpty() && album.isEmpty();
    if (inferred && !input.matches("(?:我|我的)?(?:收藏|喜欢的歌)")) {
      Matcher parsed = BY.matcher(input);
      if (parsed.matches() && (input.contains("的") || input.matches(".*[\\u4e00-\\u9fa5].*"))) {
        a = parsed.group(1).trim();
        t = parsed.group(2).trim();
        if (t.matches("歌|歌曲|音乐|作品")) t = "";
      }
    }
    title = t;
    artist = a;
  }

  private static String field(Bundle b, String key) {
    if (b == null) return "";
    String s = b.getString(key, "");
    return s == null || s.length() > 160 ? "" : s.trim();
  }

  static String norm(String s) {
    return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{P}《》]+", "");
  }

  String keyword() {
    return !title.isEmpty() ? title : !artist.isEmpty() ? artist : !album.isEmpty() ? album : query;
  }

  boolean structured() {
    return !(title.isEmpty() && artist.isEmpty() && album.isEmpty());
  }

  List<Track> matches(List<Track> results) {
    ArrayList<Track> ranked = new ArrayList<>();
    for (Track track : results) if (score(track) > 0) ranked.add(track);
    ranked.sort((l, r) -> Integer.compare(score(r), score(l)));
    return ranked;
  }

  private int score(Track t) {
    String song = norm(t.title),
        singer = norm(t.artist),
        record = norm(t.album),
        q = norm(query),
        expected = norm(title),
        by = norm(artist);
    if (inferred && !q.isEmpty() && q.equals(song)) return 110;
    if (!by.isEmpty() && !singer.equals(by)) {
      boolean member = false;
      for (String name : t.artist.split("(?:\\s+[/&]\\s+|、|,|，|;|；|(?i:\\s+(?:feat\\.?|ft\\.?)\\s+))"))
        if (norm(name).equals(by)) member = true;
      if (!member) return 0;
    }
    if (!album.isEmpty() && !record.contains(norm(album))) return 0;
    if (!expected.isEmpty()) {
      if (song.equals(expected)) return singer.equals(by) ? 105 : 100;
      String base = t.title.replaceFirst("[（(\\[].*$", "");
      return norm(base).equals(expected) ? 80 : 0;
    }
    if (!by.isEmpty() || !album.isEmpty()) return 70;
    if (q.isEmpty()) return 0;
    if (q.equals(singer + song) || q.equals(song + singer)) return 90;
    if (singer.equals(q)) return 60;
    if (record.equals(q)) return 45;
    return song.contains(q) ? 35 : 0;
  }
}

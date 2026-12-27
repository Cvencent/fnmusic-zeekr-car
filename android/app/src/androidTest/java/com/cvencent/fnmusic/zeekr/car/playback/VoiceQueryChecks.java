package com.cvencent.fnmusic.zeekr.car.playback;

import android.os.Bundle;
import com.cvencent.fnmusic.zeekr.car.fnos.Track;
import java.util.Arrays;
import java.util.List;

/** Synthetic metadata only. Cover ambiguous titles without querying the network. */
public final class VoiceQueryChecks {
  private static Track song(String title, String artist) {
    Track t = new Track();
    t.title = title;
    t.artist = artist;
    return t;
  }

  private static void check(boolean ok, String label) {
    if (!ok) throw new AssertionError(label);
  }

  public static void run() {
    Track target = song("风的方向", "测试甲");
    Track sameTitle = song(target.title, "测试乙");
    Track similarName = song(target.title, "测试甲乐团");
    Track duet = song(target.title, "测试乙 / 测试甲");
    Track longer = song("风的方向之外（现场）", "测试甲");
    List<Track> all = Arrays.asList(sameTitle, similarName, longer, target, duet);
    Bundle fields = new Bundle();
    fields.putString("android.intent.extra.title", target.title);
    fields.putString("android.intent.extra.artist", target.artist);
    List<Track> expected = Arrays.asList(target, duet);
    check(new VoiceQuery("", fields).matches(all).equals(expected), "explicit artist or title");
    check(new VoiceQuery("用飞牛音乐播放测试甲的风的方向", null).matches(all).equals(expected),
        "spoken artist or title");
    check(new VoiceQuery("我想听风的方向", null).matches(all).contains(target), "title contains de");
    check(new VoiceQuery("播放测试丙的风的方向", null).matches(all).isEmpty(), "wrong artist");
    check(new VoiceQuery("播放测试甲的歌", null).matches(all).contains(target), "artist only");
    check(new VoiceQuery("播放我喜欢的歌", null).keyword().equals("我喜欢的歌"), "favorites");
    fields.putString("android.intent.extra.album", "另一张专辑");
    check(new VoiceQuery("", fields).matches(all).isEmpty(), "wrong album");
  }
}

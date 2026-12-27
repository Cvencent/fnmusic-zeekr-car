package com.cvencent.fnmusic.zeekr.car.playback;

import android.content.Context;
import com.cvencent.fnmusic.zeekr.car.fnos.Track;
import java.io.*;
import java.nio.*;
import java.util.*;

/** Short, low-level calibration pulses. No recordings or remote files. */
final class SoundCheck {
  static List<Track> tracks() {
    List<Track> result = new ArrayList<>();
    for (int hz : new int[] {440, 660}) {
      Track t = new Track();
      t.guid = "tone-" + hz;
      t.title = "试音 " + hz + " Hz";
      t.artist = "本机生成";
      t.album = "音频自检";
      t.durationMs = 30000;
      result.add(t);
    }
    return result;
  }

  static File file(Context context, Track track) throws IOException {
    int hz = "tone-440".equals(track.guid) ? 440 : 660;
    int sampleRate = 16000, frames = sampleRate * 30;
    File f = new File(context.getCacheDir(), "check-" + hz + ".wav");
    if (f.length() == 44 + frames * 2) return f;
    ByteBuffer buf = ByteBuffer.allocate(44 + frames * 2).order(ByteOrder.LITTLE_ENDIAN);
    buf.putInt(0x46464952).putInt(36 + frames * 2).putInt(0x45564157).putInt(0x20746d66).putInt(16);
    buf.putShort((short) 1)
        .putShort((short) 1)
        .putInt(sampleRate)
        .putInt(2 * sampleRate)
        .putShort((short) 2)
        .putShort((short) 16);
    buf.putInt(0x61746164).putInt(frames * 2);
    for (int i = 0; i < frames; i++) {
      double t = (i % sampleRate) / (double) sampleRate;
      double envelope = Math.max(0, Math.min(1, Math.min(t, .28 - t) * 50));
      buf.putShort((short) (1400 * envelope * Math.sin(2 * Math.PI * hz * t)));
    }
    try (FileOutputStream os = new FileOutputStream(f)) {
      os.write(buf.array());
    }
    return f;
  }

  static final String CAPTIONS =
      "[00:00.00]离线试音 · 请在驻车时测试\n"
          + "[00:03.00]可点暂停，再继续播放\n"
          + "[00:07.00]可用上一首、下一首切换频率\n"
          + "[00:13.00]检查屏幕上是否显示试音频率\n"
          + "[00:19.00]离线试音不需要连接飞牛\n"
          + "[00:25.00]试音即将结束";
}

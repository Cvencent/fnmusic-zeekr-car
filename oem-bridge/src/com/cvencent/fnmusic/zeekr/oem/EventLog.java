package com.cvencent.fnmusic.zeekr.oem;

import android.util.Log;

/** Minimal logcat-only logger for the injected OEM bridge. */
public final class EventLog {
  private static final String TAG = "FnZeekrOem";

  private EventLog() {}

  private static final java.util.ArrayDeque<String> lines = new java.util.ArrayDeque<>();
  static synchronized String recent() { return android.text.TextUtils.join("\n", lines); }
  public static synchronized void log(String tag, String message) {
    if (lines.size() >= 12) lines.removeFirst();
    lines.addLast(tag + "   " + message);
    Log.i(TAG, tag + " " + message);
  }
}

package com.cvencent.fnmusic.zeekr.oem;

import android.util.Log;

/** Minimal logcat-only logger for the injected OEM bridge. */
public final class EventLog {
  private static final String TAG = "FnZeekrOem";

  private EventLog() {}

  public static void log(String tag, String message) {
    Log.i(TAG, tag + " " + message);
  }
}

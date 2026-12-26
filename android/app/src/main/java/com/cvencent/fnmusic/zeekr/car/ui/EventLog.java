package com.cvencent.fnmusic.zeekr.car.ui;

import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 实车握手探针日志：记录媒体中心调用、媒体按钮、语音搜索、播放事件与调用方包名。
 */
public final class EventLog {
    private static final int MAX = 400;
    private static final List<String> ENTRIES = new ArrayList<>();
    private static final List<Runnable> LISTENERS = new ArrayList<>();
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private EventLog() {
    }

    public static synchronized void log(String tag, String message) {
        String line = FMT.format(new Date()) + " [" + tag + "] " + message;
        ENTRIES.add(line);
        while (ENTRIES.size() > MAX) {
            ENTRIES.remove(0);
        }
        for (Runnable r : LISTENERS) {
            MAIN.post(r);
        }
    }

    public static synchronized List<String> snapshot() {
        return new ArrayList<>(ENTRIES);
    }

    public static synchronized void clear() {
        ENTRIES.clear();
        for (Runnable r : LISTENERS) {
            MAIN.post(r);
        }
    }

    public static synchronized void addListener(Runnable listener) {
        if (!LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static synchronized void removeListener(Runnable listener) {
        LISTENERS.remove(listener);
    }
}

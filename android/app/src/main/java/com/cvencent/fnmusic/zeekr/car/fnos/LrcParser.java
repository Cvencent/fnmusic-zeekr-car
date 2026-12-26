package com.cvencent.fnmusic.zeekr.car.fnos;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 标准 LRC 时间轴解析，支持多时间标签与 offset。 */
public final class LrcParser {
    private static final Pattern TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET = Pattern.compile("\\[offset:([+-]?\\d+)\\]", Pattern.CASE_INSENSITIVE);

    public static final class Line {
        public final long timeMs;
        public final String text;

        public Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    private LrcParser() {
    }

    public static List<Line> parse(String lrc) {
        List<Line> out = new ArrayList<>();
        if (lrc == null || lrc.trim().isEmpty()) {
            return out;
        }
        int offsetMs = 0;
        Matcher om = OFFSET.matcher(lrc);
        if (om.find()) {
            try {
                offsetMs = Integer.parseInt(om.group(1));
            } catch (Exception ignored) {
            }
        }
        for (String raw : lrc.split("\\r?\\n")) {
            Matcher m = TAG.matcher(raw);
            if (!m.find()) {
                continue;
            }
            String text = m.replaceAll("").trim();
            if (text.isEmpty()) {
                continue;
            }
            m.reset();
            while (m.find()) {
                int min = Integer.parseInt(m.group(1));
                int sec = Integer.parseInt(m.group(2));
                String frac = m.group(3);
                int ms = 0;
                if (frac != null) {
                    if (frac.length() == 1) ms = Integer.parseInt(frac) * 100;
                    else if (frac.length() == 2) ms = Integer.parseInt(frac) * 10;
                    else ms = Integer.parseInt(frac.substring(0, 3));
                }
                long t = (min * 60L + sec) * 1000L + ms + offsetMs;
                out.add(new Line(Math.max(0, t), text));
            }
        }
        Collections.sort(out, new Comparator<Line>() {
            @Override
            public int compare(Line a, Line b) {
                return Long.compare(a.timeMs, b.timeMs);
            }
        });
        return out;
    }

    public static String currentText(List<Line> lines, long positionMs) {
        String text = "";
        for (Line line : lines) {
            if (line.timeMs <= positionMs + 250) {
                text = line.text;
            } else {
                break;
            }
        }
        return text;
    }
}

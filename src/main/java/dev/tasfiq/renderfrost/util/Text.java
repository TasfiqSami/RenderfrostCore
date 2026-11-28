package dev.tasfiq.renderfrost.util;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

public final class Text {

    private Text() {
    }

    public static String date(long millis, String zone, String pattern) {
        ZoneId id;
        try {
            id = ZoneId.of(zone);
        } catch (Exception ex) {
            id = ZoneOffset.UTC;
        }
        DateTimeFormatter formatter;
        try {
            formatter = DateTimeFormatter.ofPattern(pattern);
        } catch (IllegalArgumentException ex) {
            formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z");
        }
        return formatter.format(Instant.ofEpochMilli(millis).atZone(id));
    }

    public static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, Math.max(0, max - 1)) + "…";
    }

    /** Joins {@code args[from..]} with single spaces. */
    public static String join(String[] args, int from) {
        if (from >= args.length) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < args.length; i++) {
            if (i > from) {
                sb.append(' ');
            }
            sb.append(args[i]);
        }
        return sb.toString();
    }

    /** Escapes Discord markdown control characters so user text cannot break message formatting. */
    public static String escapeDiscord(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length() + 8);
        for (char c : text.toCharArray()) {
            if ("\\*_`~|>#-[]()".indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }
}

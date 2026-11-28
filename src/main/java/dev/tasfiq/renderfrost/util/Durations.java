package dev.tasfiq.renderfrost.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses and formats punishment durations.
 *
 * <p>Accepted units: {@code s} seconds, {@code m} minutes, {@code h} hours, {@code d} days,
 * {@code w} weeks, {@code mo} months (30 days), {@code y} years (365 days).
 * Units can be combined: {@code 1d12h}, {@code 2w3d}.</p>
 */
public final class Durations {

    public static final long SECOND = 1000L;
    public static final long MINUTE = 60L * SECOND;
    public static final long HOUR = 60L * MINUTE;
    public static final long DAY = 24L * HOUR;
    public static final long WEEK = 7L * DAY;
    public static final long MONTH = 30L * DAY;
    public static final long YEAR = 365L * DAY;

    private static final long MAX = 100L * YEAR;

    private static final Pattern FULL = Pattern.compile("^(?:\\d+(?:mo|y|w|d|h|m|s))+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PART = Pattern.compile("(\\d+)(mo|y|w|d|h|m|s)", Pattern.CASE_INSENSITIVE);

    private Durations() {
    }

    /** @return the duration in milliseconds, or empty when the input is not a valid duration. */
    public static OptionalLong parse(String input) {
        if (input == null) {
            return OptionalLong.empty();
        }
        String s = input.trim();
        if (!FULL.matcher(s).matches()) {
            return OptionalLong.empty();
        }
        Matcher m = PART.matcher(s);
        long total = 0;
        try {
            while (m.find()) {
                long amount = Long.parseLong(m.group(1));
                long unit = switch (m.group(2).toLowerCase(Locale.ROOT)) {
                    case "s" -> SECOND;
                    case "m" -> MINUTE;
                    case "h" -> HOUR;
                    case "d" -> DAY;
                    case "w" -> WEEK;
                    case "mo" -> MONTH;
                    case "y" -> YEAR;
                    default -> 0L;
                };
                total = Math.addExact(total, Math.multiplyExact(amount, unit));
                if (total > MAX) {
                    return OptionalLong.empty();
                }
            }
        } catch (ArithmeticException | NumberFormatException ex) {
            return OptionalLong.empty();
        }
        return total <= 0 ? OptionalLong.empty() : OptionalLong.of(total);
    }

    public static boolean isDuration(String input) {
        return parse(input).isPresent();
    }

    /** Human readable duration, at most three units, e.g. "1 year 2 days 3 hours". */
    public static String format(long millis) {
        if (millis < SECOND) {
            return "less than a second";
        }
        long remaining = millis;
        List<String> parts = new ArrayList<>();
        long[] sizes = {YEAR, MONTH, DAY, HOUR, MINUTE, SECOND};
        String[] names = {"year", "month", "day", "hour", "minute", "second"};
        for (int i = 0; i < sizes.length && parts.size() < 3; i++) {
            long amount = remaining / sizes[i];
            if (amount > 0) {
                parts.add(amount + " " + names[i] + (amount == 1 ? "" : "s"));
                remaining -= amount * sizes[i];
            }
        }
        return String.join(" ", parts);
    }
}

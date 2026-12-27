package dev.nixoly.nixlib.utils;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public final class TimeUtils {

    private static final long MINUTE = 60L;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * HOUR;

    private TimeUtils() {}

    public record Units(String day, String hour, String minute, String second) {

        public static final Units SHORT = new Units("d", "h", "m", "s");

        public Units {
            Objects.requireNonNull(day, "day");
            Objects.requireNonNull(hour, "hour");
            Objects.requireNonNull(minute, "minute");
            Objects.requireNonNull(second, "second");
        }
    }

    public static Duration parse(String input) {
        if (input == null) {
            throw new IllegalArgumentException("duration is null");
        }
        String text = input.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            throw new IllegalArgumentException("duration is empty");
        }
        long seconds = 0L;
        int i = 0;
        int length = text.length();
        try {
            while (i < length) {
                if (Character.isWhitespace(text.charAt(i))) {
                    i++;
                    continue;
                }
                int numberStart = i;
                while (i < length && isAsciiDigit(text.charAt(i))) {
                    i++;
                }
                if (numberStart == i) {
                    throw new IllegalArgumentException("expected a number at position " + numberStart + " in '" + input + "'");
                }
                long amount = Long.parseLong(text, numberStart, i, 10);
                while (i < length && Character.isWhitespace(text.charAt(i))) {
                    i++;
                }
                int unitStart = i;
                while (i < length && Character.isLetter(text.charAt(i))) {
                    i++;
                }
                long unit = unitStart == i ? 1L : unitSeconds(text.substring(unitStart, i), input);
                seconds = Math.addExact(seconds, Math.multiplyExact(amount, unit));
            }
        } catch (ArithmeticException | NumberFormatException e) {
            throw new IllegalArgumentException("duration too long: '" + input + "'", e);
        }
        return Duration.ofSeconds(seconds);
    }

    public static Optional<Duration> tryParse(String input) {
        try {
            return Optional.of(parse(input));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public static String format(Duration duration) {
        return format(duration, 4, Units.SHORT);
    }

    public static String format(Duration duration, int maxUnits) {
        return format(duration, maxUnits, Units.SHORT);
    }

    public static String format(Duration duration, int maxUnits, Units units) {
        if (maxUnits < 1) {
            throw new IllegalArgumentException("maxUnits must be at least 1");
        }
        long total = Math.max(0L, duration.getSeconds());
        StringBuilder out = new StringBuilder(16);
        int left = append(out, total / DAY, units.day(), maxUnits);
        left = append(out, total % DAY / HOUR, units.hour(), left);
        left = append(out, total % HOUR / MINUTE, units.minute(), left);
        append(out, total % MINUTE, units.second(), left);
        return out.length() == 0 ? "0" + units.second() : out.toString();
    }

    private static int append(StringBuilder out, long amount, String label, int left) {
        if (amount == 0L || left == 0) {
            return left;
        }
        if (out.length() > 0) {
            out.append(' ');
        }
        out.append(amount).append(label);
        return left - 1;
    }

    public static long toTicks(Duration duration) {
        if (duration.isNegative() || duration.isZero()) {
            return 0L;
        }
        long millis = duration.toMillis();
        return Math.max(1L, (millis + 49L) / 50L);
    }

    public static String formatClock(Duration duration) {
        long total = Math.max(0L, duration.getSeconds());
        long hours = total / HOUR;
        StringBuilder out = new StringBuilder(8);
        if (hours > 0L) {
            pad(out, hours).append(':');
        }
        pad(out, total % HOUR / MINUTE).append(':');
        return pad(out, total % MINUTE).toString();
    }

    private static StringBuilder pad(StringBuilder out, long value) {
        if (value < 10L) {
            out.append('0');
        }
        return out.append(value);
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static long unitSeconds(String unit, String input) {
        return switch (unit) {
            case "s", "sec", "secs", "second", "seconds" -> 1L;
            case "m", "min", "mins", "minute", "minutes" -> MINUTE;
            case "h", "hr", "hrs", "hour", "hours" -> HOUR;
            case "d", "day", "days" -> DAY;
            case "w", "week", "weeks" -> 7L * DAY;
            case "mo", "month", "months" -> 30L * DAY;
            case "y", "yr", "yrs", "year", "years" -> 365L * DAY;
            default -> throw new IllegalArgumentException("unknown time unit '" + unit + "' in '" + input + "'");
        };
    }
}

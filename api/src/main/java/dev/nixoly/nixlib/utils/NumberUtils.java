package dev.nixoly.nixlib.utils;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.Optional;

public final class NumberUtils {

    private static final int[] POWERS_OF_TEN = {1, 10, 100, 1_000, 10_000, 100_000, 1_000_000};
    private static final ThreadLocal<DecimalFormat> COMPACT_2DP = ThreadLocal.withInitial(
            () -> new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US)));

    private static final String[] SUFFIXES = {"", "K", "M", "B", "T", "Q"};

    private NumberUtils() {}

    public static Optional<Integer> tryInt(String s) {
        if (s == null) return Optional.empty();
        try { return Optional.of(Integer.parseInt(s.trim())); }
        catch (NumberFormatException e) { return Optional.empty(); }
    }

    public static Optional<Long> tryLong(String s) {
        if (s == null) return Optional.empty();
        try { return Optional.of(Long.parseLong(s.trim())); }
        catch (NumberFormatException e) { return Optional.empty(); }
    }

    public static Optional<Double> tryDouble(String s) {
        if (s == null) return Optional.empty();
        try {
            double value = Double.parseDouble(s.trim());
            return Double.isFinite(value) ? Optional.of(value) : Optional.empty();
        } catch (NumberFormatException e) { return Optional.empty(); }
    }

    public static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    public static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(value, max));
    }

    public static String formatWithCommas(long value) {
        String digits = Long.toString(value);
        int start = value < 0 ? 1 : 0;
        if (digits.length() - start <= 3) return digits;
        StringBuilder out = new StringBuilder(digits.length() + digits.length() / 3).append(digits, 0, start);
        int group = (digits.length() - start) % 3;
        if (group == 0) group = 3;
        out.append(digits, start, start + group);
        for (int i = start + group; i < digits.length(); i += 3) {
            out.append(',').append(digits, i, i + 3);
        }
        return out.toString();
    }

    public static String formatCompact(long value) {
        double v = Math.abs((double) value);
        if (v < 1000) return Long.toString(value);
        int idx = 0;
        while (v >= 999.995 && idx < SUFFIXES.length - 1) {
            v /= 1000d;
            idx++;
        }
        return (value < 0 ? "-" : "") + twoDecimals(v) + SUFFIXES[idx];
    }

    public static String formatPercent(double ratio) {
        return twoDecimals(ratio * 100d) + "%";
    }

    public static String formatFixed(double value, int decimals) {
        if (decimals < 0 || decimals >= POWERS_OF_TEN.length) {
            throw new IllegalArgumentException("decimals must be between 0 and " + (POWERS_OF_TEN.length - 1) + ", got " + decimals);
        }
        int scale = POWERS_OF_TEN[decimals];
        double scaled = Math.abs(value) * scale;
        if (!(scaled < 1e9) || Math.abs(scaled - Math.floor(scaled) - 0.5d) < 1e-6) {
            return String.format(Locale.ROOT, "%." + decimals + "f", value);
        }
        int units = (int) (scaled + 0.5d);
        StringBuilder out = new StringBuilder(16);
        if (Double.compare(value, 0d) < 0) {
            out.append('-');
        }
        out.append(units / scale);
        if (decimals > 0) {
            out.append('.');
            int fraction = units % scale;
            for (int digit = scale / 10; digit > 0; digit /= 10) {
                out.append((char) ('0' + fraction / digit % 10));
            }
        }
        return out.toString();
    }

    private static String twoDecimals(double value) {
        double scaled = value * 100d;
        double rest = scaled - Math.floor(scaled);
        if (!(value >= 0d && value < 999d) || Math.abs(rest - 0.5d) < 1e-6) {
            return COMPACT_2DP.get().format(value);
        }
        int cents = (int) (scaled + 0.5d);
        int fraction = cents % 100;
        if (fraction == 0) return Integer.toString(cents / 100);
        StringBuilder out = new StringBuilder(8).append(cents / 100).append('.').append(fraction / 10);
        return (fraction % 10 == 0 ? out : out.append(fraction % 10)).toString();
    }
}

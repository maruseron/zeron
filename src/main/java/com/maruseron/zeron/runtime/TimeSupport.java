package com.maruseron.zeron.runtime;

/// Host-side support for `zeron.time.Timestamp`. Public values stay Zeron-owned; this helper
/// formats an epoch-second and nanosecond pair as canonical UTC ISO-8601 text.
public final class TimeSupport {
    private static final long SECONDS_PER_DAY = 86_400L;
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private TimeSupport() {}

    public static String formatTimestamp(final long epochSeconds, final int nanoseconds) {
        if (nanoseconds < 0 || nanoseconds > 999_999_999) {
            throw new IllegalArgumentException("Timestamp nanoseconds must be in 0..999999999.");
        }
        final long days = Math.floorDiv(epochSeconds, SECONDS_PER_DAY);
        final var secondOfDay = (int) Math.floorMod(epochSeconds, SECONDS_PER_DAY);
        final int hour = secondOfDay / 3600;
        final int minute = (secondOfDay % 3600) / 60;
        final int second = secondOfDay % 60;

        final long z = days + 719_468L;
        final long era = (z >= 0 ? z : z - 146_096L) / 146_097L;
        final long dayOfEra = z - era * 146_097L;
        final long yearOfEra = (dayOfEra - dayOfEra / 1_460L + dayOfEra / 36_524L
                - dayOfEra / 146_096L) / 365L;
        long year = yearOfEra + era * 400L;
        final long dayOfYear = dayOfEra - (365L * yearOfEra + yearOfEra / 4L - yearOfEra / 100L);
        final long monthPart = (5L * dayOfYear + 2L) / 153L;
        final int day = (int) (dayOfYear - (153L * monthPart + 2L) / 5L + 1L);
        final int month = (int) (monthPart < 10L ? monthPart + 3L : monthPart - 9L);
        if (month <= 2) year += 1L;

        final var text = new StringBuilder(32);
        appendYear(text, year);
        text.append('-');
        final var monthText = Integer.toString(month);
        if (month < 10) text.append('0');
        text.append(monthText).append('-');
        final var dayText = Integer.toString(day);
        if (day < 10) text.append('0');
        text.append(dayText).append('T');
        appendTwoDigits(text, hour);
        text.append(':');
        appendTwoDigits(text, minute);
        text.append(':');
        appendTwoDigits(text, second);
        appendFraction(text, nanoseconds);
        text.append('Z');
        return text.toString();
    }

    private static void appendYear(final StringBuilder text, final long year) {
        if (year < 0) {
            text.append('-');
            final var magnitude = Long.toString(-year);
            for (int index = magnitude.length(); index < 4; index++) text.append('0');
            text.append(magnitude);
            return;
        }
        if (year > 9999L) {
            text.append('+').append(year);
            return;
        }
        final var digits = Long.toString(year);
        for (int index = digits.length(); index < 4; index++) text.append('0');
        text.append(digits);
    }

    private static void appendTwoDigits(final StringBuilder text, final int value) {
        if (value < 10) text.append('0');
        text.append(value);
    }

    private static void appendFraction(final StringBuilder text, final int nanoseconds) {
        if (nanoseconds == 0) return;
        final var digits = String.format(java.util.Locale.ROOT, "%09d", nanoseconds);
        text.append('.');
        if (nanoseconds % 1_000_000 == 0) {
            text.append(digits, 0, 3);
        } else if (nanoseconds % 1_000 == 0) {
            text.append(digits, 0, 6);
        } else {
            text.append(digits);
        }
    }
}

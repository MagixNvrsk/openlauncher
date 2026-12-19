package com.benny.openlauncher.util;

import java.util.List;

/**
 * Pure Java rules for the parent-configured call/SMS filter.
 *
 * <p>Numbers are compared by digits, tolerating formatting and the common
 * {@code +7}/{@code 8} prefix difference for 10-digit national numbers.</p>
 */
public final class KidsCommunicationPolicy {
    public static final int MODE_ALLOWLIST = 0;
    public static final int MODE_BLOCKLIST = 1;

    private KidsCommunicationPolicy() { }

    public static int normalizeMode(int mode) {
        return mode == MODE_BLOCKLIST ? MODE_BLOCKLIST : MODE_ALLOWLIST;
    }

    public static String digitsOnly(String raw) {
        if (raw == null) return "";
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') result.append(c);
        }
        return result.toString();
    }

    public static boolean isValidNumber(String raw) {
        return digitsOnly(raw).length() >= 3;
    }

    /** Stable conversation key for local SMS logs (last 10 digits when present). */
    public static String conversationKey(String raw) {
        String digits = digitsOnly(raw);
        if (digits.length() > 10) return digits.substring(digits.length() - 10);
        return digits;
    }

    public static boolean sameNumber(String first, String second) {
        String a = digitsOnly(first);
        String b = digitsOnly(second);
        if (!isValidNumber(a) || !isValidNumber(b)) return false;
        if (a.equals(b)) return true;
        if (a.length() >= 10 && b.length() >= 10) {
            return a.substring(a.length() - 10).equals(b.substring(b.length() - 10));
        }
        return false;
    }

    public static boolean isAllowed(String number, int mode,
                                    List<String> allowedNumbers,
                                    List<String> blockedNumbers) {
        boolean allowed = containsNumber(allowedNumbers, number);
        if (normalizeMode(mode) == MODE_ALLOWLIST) return allowed;
        return !containsNumber(blockedNumbers, number);
    }

    private static boolean containsNumber(List<String> numbers, String candidate) {
        if (numbers == null || !isValidNumber(candidate)) return false;
        for (String number : numbers) {
            if (sameNumber(number, candidate)) return true;
        }
        return false;
    }
}

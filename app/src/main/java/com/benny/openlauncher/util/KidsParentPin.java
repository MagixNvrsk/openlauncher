package com.benny.openlauncher.util;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.UnsupportedEncodingException;
import java.security.MessageDigest;

/**
 * Shared parent-PIN verification for non-parent screens (exiting Screen Pinning from
 * KidsHome). Uses the same {@code kid_parent_security} preferences and SHA-256(salt + PIN)
 * format as {@code KidsParentActivity}, including failed-attempt throttling.
 */
public final class KidsParentPin {
    public static final int RESULT_OK = 1;
    public static final int RESULT_WRONG = 0;
    public static final int RESULT_LOCKED = -1;
    public static final int RESULT_NOT_SET = -2;

    private static final String PREFS = "kid_parent_security";
    private static final String KEY_SALT = "pin_salt";
    private static final String KEY_HASH = "pin_hash";
    private static final int MAX_ATTEMPTS = 5;
    private static final long LOCK_MS = 30000L;

    private KidsParentPin() { }

    public static boolean hasPin(Context context) {
        if (context == null) return false;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return prefs.contains(KEY_HASH)
                    && prefs.getString(KEY_HASH, "").length() > 0;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static long remainingLockSeconds(Context context) {
        if (context == null) return 0L;
        try {
            long lockUntil = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getLong("pin_lock_until", 0L);
            long remaining = lockUntil - System.currentTimeMillis();
            return remaining <= 0L ? 0L : (remaining + 999L) / 1000L;
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }

    public static int verifyPin(Context context, String pin) {
        if (context == null) return RESULT_WRONG;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String saltText = prefs.getString(KEY_SALT, "");
            String expected = prefs.getString(KEY_HASH, "");
            if (saltText.length() != 32 || expected.length() == 0) return RESULT_NOT_SET;
            long now = System.currentTimeMillis();
            long lockUntil = prefs.getLong("pin_lock_until", 0L);
            if (now < lockUntil) return RESULT_LOCKED;

            if (pin != null && pin.length() == 4) {
                byte[] salt = fromHex(saltText);
                String actual = hash(pin, salt);
                if (MessageDigest.isEqual(expected.getBytes("UTF-8"),
                        actual.getBytes("UTF-8"))) {
                    prefs.edit().putInt("failed_attempts", 0)
                            .putLong("pin_lock_until", 0L).apply();
                    return RESULT_OK;
                }
            }
            int failed = prefs.getInt("failed_attempts", 0) + 1;
            if (failed >= MAX_ATTEMPTS) {
                prefs.edit().putInt("failed_attempts", 0)
                        .putLong("pin_lock_until", now + LOCK_MS).apply();
                return RESULT_LOCKED;
            }
            prefs.edit().putInt("failed_attempts", failed)
                    .putLong("pin_lock_until", 0L).apply();
            return RESULT_WRONG;
        } catch (RuntimeException | UnsupportedEncodingException error) {
            return RESULT_WRONG;
        }
    }

    private static String hash(String pin, byte[] salt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(salt);
            return toHex(digest.digest(pin.getBytes("UTF-8")));
        } catch (Exception error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte value : bytes) out.append(String.format(java.util.Locale.US, "%02x", value & 0xff));
        return out.toString();
    }

    private static byte[] fromHex(String value) {
        byte[] bytes = new byte[value.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }
}

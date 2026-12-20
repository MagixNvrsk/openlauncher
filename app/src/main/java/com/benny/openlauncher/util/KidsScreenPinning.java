package com.benny.openlauncher.util;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * Thin wrapper around the built-in Screen Pinning / lock-task APIs (API 21+). This is a
 * best-effort barrier only: KidsHome is neither a Device Owner nor allowlisted for lock task, so
 * {@code startLockTask()} enters user-initiated screen pinning. The system controls unpinning
 * (hold Back + Overview, optionally asking for the device credential); emergency calls are never
 * blocked and system UI/notifications may remain reachable depending on the Android version/OEM.
 */
public final class KidsScreenPinning {
    private static final String PREFS = "kid_screen_pinning";
    private static final String KEY_AUTO_PIN = "auto_pin";
    private static final String KEY_PIN_REQUESTED = "pin_requested";
    private static final String KEY_PARENT_UNLOCK_ONCE = "parent_unlock_once";

    private KidsScreenPinning() { }

    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= 21;
    }

    public static boolean isAutoPinEnabled(Context context) {
        if (context == null) return false;
        try {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_AUTO_PIN, false);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static void setAutoPinEnabled(Context context, boolean enabled) {
        if (context == null) return;
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_AUTO_PIN, enabled).apply();
        } catch (RuntimeException ignored) { }
    }

    /** Requests a one-shot pin when KidsHome next resumes. */
    public static void requestPinOnce(Context context) {
        if (context == null) return;
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_PIN_REQUESTED, true).apply();
        } catch (RuntimeException ignored) { }
    }

    public static boolean consumePinRequest(Context context) {
        if (context == null) return false;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            boolean requested = prefs.getBoolean(KEY_PIN_REQUESTED, false);
            if (requested) prefs.edit().putBoolean(KEY_PIN_REQUESTED, false).apply();
            return requested;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** Suppresses automatic re-pinning for the next KidsHome resume after a parent unlock. */
    public static void markParentUnlock(Context context) {
        if (context == null) return;
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_PARENT_UNLOCK_ONCE, true).apply();
        } catch (RuntimeException ignored) { }
    }

    public static boolean consumeParentUnlock(Context context) {
        if (context == null) return false;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            boolean suppressed = prefs.getBoolean(KEY_PARENT_UNLOCK_ONCE, false);
            if (suppressed) prefs.edit().putBoolean(KEY_PARENT_UNLOCK_ONCE, false).apply();
            return suppressed;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean isPinned(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 21) return false;
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(
                    Context.ACTIVITY_SERVICE);
            if (manager == null) return false;
            if (Build.VERSION.SDK_INT >= 23) {
                return manager.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE;
            }
            //noinspection deprecation
            return manager.isInLockTaskMode();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean startPinSafely(Activity activity) {
        if (activity == null || Build.VERSION.SDK_INT < 21) return false;
        try {
            if (isPinned(activity)) return true;
            activity.startLockTask();
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static void stopPinSafely(Activity activity) {
        if (activity == null || Build.VERSION.SDK_INT < 21) return;
        try {
            if (isPinned(activity)) activity.stopLockTask();
        } catch (RuntimeException ignored) { }
    }

    /** True when the device has a secure lock screen (PIN, pattern or password). */
    public static boolean isDeviceSecure(Context context) {
        if (context == null) return false;
        try {
            KeyguardManager keyguard = (KeyguardManager) context.getSystemService(
                    Context.KEYGUARD_SERVICE);
            if (keyguard == null) return false;
            if (Build.VERSION.SDK_INT >= 23) return keyguard.isDeviceSecure();
            //noinspection deprecation
            return keyguard.isKeyguardSecure();
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}

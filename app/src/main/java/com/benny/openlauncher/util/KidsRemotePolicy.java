package com.benny.openlauncher.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Pure policy constants and validators for the remote scope (stage 2+):
 * per-application time mode, default online access state, sync interval presets,
 * and the effective time-limit mapping used when a child launches an app (stage 3).
 */
public final class KidsRemotePolicy {
    public static final String TIME_MODE_NOT_CONFIGURED = "not_configured";
    public static final String TIME_MODE_UNLIMITED = "unlimited";
    public static final String TIME_MODE_LIMITED = "limited";

    /** Allowed sync interval presets in minutes (minimum 15). */
    public static final List<Integer> SYNC_INTERVAL_PRESETS =
            Collections.unmodifiableList(Arrays.asList(15, 30, 60, 120, 240));
    public static final int DEFAULT_SYNC_INTERVAL_MINUTES = 15;

    private KidsRemotePolicy() { }

    public static boolean isValidTimeMode(String timeMode) {
        return TIME_MODE_NOT_CONFIGURED.equals(timeMode)
                || TIME_MODE_UNLIMITED.equals(timeMode)
                || TIME_MODE_LIMITED.equals(timeMode);
    }

    public static String normalizeTimeMode(String timeMode) {
        return isValidTimeMode(timeMode) ? timeMode : TIME_MODE_NOT_CONFIGURED;
    }

    /** True when an approved application may be shown on the child screen. */
    public static boolean isAppVisible(String timeMode) {
        return !TIME_MODE_NOT_CONFIGURED.equals(normalizeTimeMode(timeMode));
    }

    public static boolean isValidDailyMinutes(int minutes) {
        return minutes > 0;
    }

    public static boolean isValidSyncIntervalMinutes(int minutes) {
        return SYNC_INTERVAL_PRESETS.contains(minutes);
    }

    public static int normalizeSyncIntervalMinutes(int minutes) {
        return isValidSyncIntervalMinutes(minutes) ? minutes : DEFAULT_SYNC_INTERVAL_MINUTES;
    }

    /**
     * Packages that keep the internet when the global online switch is on and their
     * per-application {@code internet_allowed} flag is set. With the global switch off
     * (the default) nothing is allowed, so every user application stays in the tunnel.
     */
    public static List<String> onlineAllowedPackages(boolean onlineEnabled,
                                                     Collection<String> policyInternetAllowed) {
        List<String> result = new ArrayList<>();
        if (!onlineEnabled || policyInternetAllowed == null) return result;
        for (String packageName : policyInternetAllowed) {
            if (packageName == null) continue;
            String clean = packageName.trim();
            if (clean.length() == 0 || result.contains(clean)) continue;
            result.add(clean);
        }
        Collections.sort(result);
        return result;
    }

    /**
     * App-level daily quota from the per-application time mode:
     * {@code limited} uses {@code daily_minutes}, other modes have no app-level quota.
     */
    public static int effectiveAppDailyMinutes(String timeMode, int dailyMinutes) {
        return TIME_MODE_LIMITED.equals(normalizeTimeMode(timeMode))
                ? Math.max(0, dailyMinutes) : 0;
    }

    /** In {@code unlimited} mode the individual and group daily quotas are cancelled. */
    public static boolean cancelsAppAndGroupDailyLimits(String timeMode) {
        return TIME_MODE_UNLIMITED.equals(normalizeTimeMode(timeMode));
    }

    /**
     * Applies the per-application time mode to the legacy app limit row:
     * {@code unlimited} cancels the app daily quota but keeps an app schedule if present;
     * {@code limited} replaces the daily quota with {@code daily_minutes} plus approved
     * extra time (the schedule of the legacy row is preserved);
     * {@code not_configured} hides the app, so there is no effective limit.
     */
    public static KidsTimeLimitPolicy.Limit appLimitForMode(String component, String timeMode,
                                                            int dailyMinutes,
                                                            KidsTimeLimitPolicy.Limit legacyAppLimit,
                                                            int approvedExtraMinutes) {
        String mode = normalizeTimeMode(timeMode);
        if (TIME_MODE_NOT_CONFIGURED.equals(mode)) return null;
        if (TIME_MODE_UNLIMITED.equals(mode)) {
            return withDailyMinutes(legacyAppLimit, 0);
        }
        int effective = Math.max(0, dailyMinutes) + Math.max(0, approvedExtraMinutes);
        if (legacyAppLimit != null && legacyAppLimit.hasSchedule) {
            return new KidsTimeLimitPolicy.Limit(legacyAppLimit.scopeType, legacyAppLimit.scopeId,
                    effective, legacyAppLimit.startMinute, legacyAppLimit.endMinute,
                    legacyAppLimit.daysMask);
        }
        return effective > 0
                ? new KidsTimeLimitPolicy.Limit("app", component, effective)
                : null;
    }

    /**
     * Applies the per-application time mode to the group limit row: {@code unlimited}
     * cancels the group daily quota but keeps the group schedule if present.
     */
    public static KidsTimeLimitPolicy.Limit groupLimitForMode(String timeMode,
                                                              KidsTimeLimitPolicy.Limit legacyGroupLimit) {
        if (legacyGroupLimit == null) return null;
        if (TIME_MODE_UNLIMITED.equals(normalizeTimeMode(timeMode))) {
            return withDailyMinutes(legacyGroupLimit, 0);
        }
        return legacyGroupLimit;
    }

    /** Returns a schedule-only copy of the limit, or {@code null} when it has no schedule. */
    private static KidsTimeLimitPolicy.Limit withDailyMinutes(KidsTimeLimitPolicy.Limit limit,
                                                              int dailyMinutes) {
        if (limit == null || !limit.hasSchedule) return null;
        return new KidsTimeLimitPolicy.Limit(limit.scopeType, limit.scopeId, dailyMinutes,
                limit.startMinute, limit.endMinute, limit.daysMask);
    }
}

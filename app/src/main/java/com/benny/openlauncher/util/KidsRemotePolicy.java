package com.benny.openlauncher.util;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Pure policy constants and validators for the remote scope (stage 2):
 * per-application time mode, default online access state and sync interval presets.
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
}

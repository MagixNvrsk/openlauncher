package com.benny.openlauncher.util;

/**
 * Pure rules for the parent-only MMS quarantine: download expiry/timeout and duplicate
 * WAP-push de-duplication. Kept free of Android imports so it can be unit-tested on the JVM.
 */
public final class KidsMmsQuarantinePolicy {
    /** A parent-requested download that reports no result after this time is treated as stale. */
    public static final long DOWNLOAD_TIMEOUT_MS = 5L * 60L * 1000L;
    /** Identical MMS notification content locations repeated within this window are duplicates. */
    public static final long PUSH_DEDUP_WINDOW_MS = 10L * 60L * 1000L;

    private KidsMmsQuarantinePolicy() { }

    public static boolean isExpired(long expiryMs, long nowMs) {
        return expiryMs > 0L && expiryMs <= nowMs;
    }

    /**
     * True when a persisted "downloading" state has no completion result (for example after the
     * app process was killed or the platform never called back) and should be reset to failed.
     */
    public static boolean isStaleDownload(String downloadState, long startedAtMs,
                                          long nowMs, long timeoutMs) {
        if (!DatabaseHelper.QUARANTINE_STATE_DOWNLOADING.equals(downloadState)) return false;
        if (timeoutMs <= 0L) return false;
        if (startedAtMs <= 0L) return true;
        if (nowMs <= startedAtMs) return false;
        return nowMs - startedAtMs > timeoutMs;
    }

    /** True when a previous push with the same content location arrived within the window. */
    public static boolean isDuplicatePush(long previousAtMs, long nowMs, long windowMs) {
        if (previousAtMs <= 0L || windowMs <= 0L) return false;
        if (nowMs < previousAtMs) return false;
        return nowMs - previousAtMs <= windowMs;
    }
}

package com.benny.openlauncher.util;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Pure helpers for the device sync client (stage 8): pairing code and client_uuid validation,
 * scope-to-API mapping for extra-time requests, server decision mapping and polling window.
 */
public final class KidsSyncPolicy {
    /** Default kids-api base URL (HTTPS only). */
    public static final String API_BASE_URL = "https://api.nexserv.ru";
    /** Polling cadence after a child requested extra time. */
    public static final long POLL_INTERVAL_MS = 30_000L;
    /** Polling stops 10 minutes after the request was created. */
    public static final long POLL_WINDOW_MS = 10 * 60_000L;

    public static final String LOCAL_STATUS_APPROVED = "approved";
    public static final String LOCAL_STATUS_DENIED = "denied";

    private static final Pattern CLIENT_UUID = Pattern.compile("^[A-Za-z0-9._:-]{4,64}$");
    private static final Pattern PAIRING_CODE = Pattern.compile("^[0-9]{8}$");
    private static final int MAX_MESSAGE_LENGTH = 500;

    private KidsSyncPolicy() { }

    public static String newClientUuid() {
        return UUID.randomUUID().toString();
    }

    public static boolean isValidClientUuid(String value) {
        return value != null && CLIENT_UUID.matcher(value).matches();
    }

    /** The server issues 8-digit one-time pairing codes valid for 10 minutes. */
    public static boolean isValidPairingCode(String code) {
        return code != null && PAIRING_CODE.matcher(code.trim()).matches();
    }

    public static String normalizePairingCode(String raw) {
        return raw == null ? "" : raw.trim();
    }

    /**
     * Maps a local time-request scope to the {@code package_name} field of the kids-api
     * pending request: an app scope becomes its package, a group scope {@code group:<id>},
     * anything else is the total daily limit.
     */
    public static String packageForScope(String scopeType, String scopeId) {
        String id = scopeId == null ? "" : scopeId;
        if ("app".equals(scopeType)) {
            int slash = id.indexOf('/');
            return slash > 0 ? id.substring(0, slash) : id;
        }
        if ("group".equals(scopeType)) {
            return "group:" + id;
        }
        return "total";
    }

    /** Activity part of an app scope, or an empty string for group/total scopes. */
    public static String activityForScope(String scopeType, String scopeId) {
        if (!"app".equals(scopeType) || scopeId == null) return "";
        int slash = scopeId.indexOf('/');
        return slash > 0 ? scopeId.substring(slash + 1) : "";
    }

    /** Human-readable note for the MAX bot card (the day is preserved for parents). */
    public static String messageForScope(String scopeType, String scopeId, String day) {
        String kind = "app".equals(scopeType) ? "app"
                : "group".equals(scopeType) ? "group" : "total";
        String value = "app".equals(scopeType)
                ? (scopeId == null ? "" : scopeId)
                : ("group".equals(scopeType) ? (scopeId == null ? "" : scopeId) : "all");
        String message = kind + " " + value + " " + (day == null ? "" : day);
        return message.length() <= MAX_MESSAGE_LENGTH
                ? message : message.substring(0, MAX_MESSAGE_LENGTH);
    }

    /** Server decision status mapped to the local kid_time_requests status; null if not final. */
    public static String localStatusForDecision(String serverStatus) {
        if ("approved".equals(serverStatus)) return LOCAL_STATUS_APPROVED;
        if ("rejected".equals(serverStatus)) return LOCAL_STATUS_DENIED;
        return null;
    }

    public static int effectiveGrantedMinutes(int grantedMinutes, int requestedMinutes) {
        if (grantedMinutes > 0) return grantedMinutes;
        return Math.max(0, requestedMinutes);
    }

    /** Polling is only useful while the 10-minute window after the request is still open. */
    public static boolean isPollingWindowOpen(long requestCreatedAtMs, long nowMs) {
        return requestCreatedAtMs > 0L && nowMs >= requestCreatedAtMs
                && nowMs - requestCreatedAtMs < POLL_WINDOW_MS;
    }
}

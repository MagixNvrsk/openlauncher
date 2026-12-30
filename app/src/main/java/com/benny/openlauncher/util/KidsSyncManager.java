package com.benny.openlauncher.util;

import android.content.Context;
import android.os.Build;

import com.benny.openlauncher.BuildConfig;
import com.benny.openlauncher.service.KidsNetworkGuardService;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Stage 8 sync client orchestration: pairing by code, one sync cycle over HTTPS
 * (pending extra-time requests out, policy and decisions in, applied transactionally),
 * and local unlink. All network calls must run on a background thread.
 */
public final class KidsSyncManager {
    private KidsSyncManager() { }

    private static String appVersion() {
        try {
            String name = BuildConfig.VERSION_NAME;
            return name == null ? "" : name;
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static String deviceName() {
        String model = Build.MODEL;
        return model == null || model.trim().isEmpty() ? "Android" : model.trim();
    }

    private static String doState(Context context) {
        try {
            if (!KidsDeviceOwnerManager.isDeviceOwner(context)) return "none";
            return KidsDeviceOwnerManager.isPaused(context) ? "paused" : "active";
        } catch (RuntimeException ignored) {
            return "unknown";
        }
    }

    private static String vpnState() {
        return KidsNetworkGuardService.isRunning() ? "connected" : "disconnected";
    }

    public static boolean isEnrolled(DatabaseHelper db) {
        return !db.getKidDeviceId().isEmpty() && !db.getKidDeviceTokenEnc().isEmpty();
    }

    /** Enrolls the device with an 8-digit pairing code; returns null on success or an error text. */
    public static String enroll(Context context, DatabaseHelper db, String rawCode) {
        String code = KidsSyncPolicy.normalizePairingCode(rawCode);
        if (!KidsSyncPolicy.isValidPairingCode(code)) {
            return "Код привязки должен состоять из 8 цифр.";
        }
        try {
            JSONObject response = KidsSyncApi.enroll(db.getKidApiBaseUrl(), code,
                    deviceName(), appVersion());
            String token = response.optString("token", "");
            int deviceId = response.optInt("device_id", 0);
            if (token.isEmpty() || deviceId <= 0) {
                return "Сервер вернул неполный ответ привязки.";
            }
            String encrypted;
            try {
                encrypted = KidsTokenCrypto.encrypt(token);
            } catch (Exception e) {
                return "Не удалось сохранить токен в Keystore устройства.";
            }
            db.setKidDeviceId(String.valueOf(deviceId));
            db.setKidDeviceTokenEnc(encrypted);
            db.setKidPolicyVersion(response.optInt("policy_version", 1));
            db.setKidSyncIntervalMinutes(response.optInt("sync_interval_minutes",
                    db.getKidSyncIntervalMinutes()));
            db.setKidLastSyncError("");
            return null;
        } catch (KidsSyncApi.ApiException e) {
            db.setKidLastSyncError(e.getMessage());
            return e.getMessage();
        }
    }

    /** Performs one sync cycle; returns null on success (or when not enrolled) else an error text. */
    public static String syncOnce(Context context, DatabaseHelper db) {
        if (!isEnrolled(db)) return null;
        String token;
        try {
            token = KidsTokenCrypto.decrypt(db.getKidDeviceTokenEnc());
        } catch (Exception e) {
            token = "";
        }
        if (token == null || token.isEmpty()) {
            String message = "Не удалось расшифровать токен устройства.";
            db.setKidLastSyncError(message);
            return message;
        }
        try {
            JSONObject payload = new JSONObject();
            payload.put("policy_version", db.getKidPolicyVersion());
            payload.put("vpn_state", vpnState());
            payload.put("do_state", doState(context));
            payload.put("app_version", appVersion());
            JSONArray pending = new JSONArray();
            List<DatabaseHelper.KidSyncTimeRequest> requests = db.getKidPendingSyncTimeRequests();
            for (DatabaseHelper.KidSyncTimeRequest request : requests) {
                JSONObject item = new JSONObject();
                item.put("client_uuid", request.clientUuid);
                item.put("package_name",
                        KidsSyncPolicy.packageForScope(request.scopeType, request.scopeId));
                item.put("activity_name",
                        KidsSyncPolicy.activityForScope(request.scopeType, request.scopeId));
                item.put("minutes", Math.max(0, Math.min(1440, request.minutes)));
                item.put("message", KidsSyncPolicy.messageForScope(
                        request.scopeType, request.scopeId, request.day));
                pending.put(item);
            }
            payload.put("pending_requests", pending);
            JSONObject response = KidsSyncApi.sync(db.getKidApiBaseUrl(), token, payload);
            JSONArray decisions = response.optJSONArray("decisions");
            if (decisions != null) applyDecisions(db, decisions);
            JSONObject policy = response.optJSONObject("policy");
            if (policy != null) applyPolicy(db, policy);
            db.setKidSyncIntervalMinutes(response.optInt("sync_interval_minutes",
                    db.getKidSyncIntervalMinutes()));
            db.setKidPolicyVersion(response.optInt("policy_version", db.getKidPolicyVersion()));
            db.setKidLastSyncAt(System.currentTimeMillis());
            db.setKidLastSyncError("");
            return null;
        } catch (KidsSyncApi.ApiException e) {
            if (e.status == 401) {
                db.clearKidSyncIdentity();
                String message = "Устройство отвязано на сервере — введите новый код привязки.";
                db.setKidLastSyncError(message);
                return message;
            }
            db.setKidLastSyncError(e.getMessage());
            return e.getMessage();
        } catch (JSONException e) {
            String message = "Некорректные данные синхронизации.";
            db.setKidLastSyncError(message);
            return message;
        }
    }

    private static void applyDecisions(DatabaseHelper db, JSONArray decisions) {
        for (int i = 0; i < decisions.length(); i++) {
            JSONObject decision = decisions.optJSONObject(i);
            if (decision == null) continue;
            String clientUuid = decision.optString("client_uuid", "");
            String status = decision.optString("status", "");
            int granted = decision.isNull("granted_minutes")
                    ? 0 : decision.optInt("granted_minutes", 0);
            db.applyKidRemoteTimeDecision(clientUuid, status, granted);
        }
    }

    private static void applyPolicy(DatabaseHelper db, JSONObject policy) {
        boolean online = policy.optBoolean("online_access_enabled", false);
        int interval = policy.optInt("sync_interval_minutes", db.getKidSyncIntervalMinutes());
        List<DatabaseHelper.KidRemoteAppPolicy> apps = new ArrayList<>();
        JSONArray appArray = policy.optJSONArray("apps");
        if (appArray != null) {
            for (int i = 0; i < appArray.length(); i++) {
                JSONObject app = appArray.optJSONObject(i);
                if (app == null) continue;
                apps.add(new DatabaseHelper.KidRemoteAppPolicy(
                        app.optString("package_name", ""),
                        app.optString("activity_name", ""),
                        app.optBoolean("approved", false),
                        app.optBoolean("internet_allowed", false),
                        app.optString("time_mode", KidsRemotePolicy.TIME_MODE_NOT_CONFIGURED),
                        app.optInt("daily_minutes", 0)));
            }
        }
        db.applyKidRemotePolicy(online, interval, apps);
    }

    /** Unlinks the device on the server (best effort) and clears local sync credentials. */
    public static String unenroll(Context context, DatabaseHelper db) {
        String token;
        try {
            token = KidsTokenCrypto.decrypt(db.getKidDeviceTokenEnc());
        } catch (Exception e) {
            token = "";
        }
        if (token != null && !token.isEmpty() && !db.getKidDeviceId().isEmpty()) {
            try {
                KidsSyncApi.unenroll(db.getKidApiBaseUrl(), token);
            } catch (KidsSyncApi.ApiException ignored) {
                // Local unlink proceeds even when the network is unavailable.
            }
        }
        db.clearKidSyncIdentity();
        KidsSyncScheduler.cancelAll(context);
        return null;
    }

    public static boolean hasRecentPendingRequests(DatabaseHelper db) {
        return db.hasKidRecentPendingTimeRequests(KidsSyncPolicy.POLL_WINDOW_MS);
    }
}

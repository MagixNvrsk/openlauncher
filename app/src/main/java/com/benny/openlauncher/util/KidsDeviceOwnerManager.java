package com.benny.openlauncher.util;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;

import com.benny.openlauncher.receivers.KidsDeviceAdminReceiver;
import com.benny.openlauncher.service.KidsNetworkGuardService;

import java.util.List;

/**
 * Device Owner wrapper for stage 4 (KIDSHOME_DEVICE_OWNER_SPEC): Lock Task allowlist and
 * features, minimal user restrictions, always-on VPN (variant A, lockdown=false), pause and
 * deactivation ({@code clearDeviceOwnerApp}). Every call is best-effort: without Device Owner
 * rights methods return false or do nothing, without crashing.
 */
public final class KidsDeviceOwnerManager {
    private static final String PREFS = "kid_device_owner";
    private static final String KEY_PAUSED = "paused";

    private KidsDeviceOwnerManager() { }

    public static ComponentName adminComponent(Context context) {
        return new ComponentName(context.getApplicationContext(), KidsDeviceAdminReceiver.class);
    }

    private static DevicePolicyManager policyManager(Context context) {
        return (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
    }

    public static boolean isDeviceOwner(Context context) {
        if (context == null) return false;
        try {
            DevicePolicyManager manager = policyManager(context);
            return manager != null && manager.isDeviceOwnerApp(context.getPackageName());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean isAdminActive(Context context) {
        if (context == null) return false;
        try {
            DevicePolicyManager manager = policyManager(context);
            return manager != null && manager.isAdminActive(adminComponent(context));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean isPaused(Context context) {
        if (context == null) return false;
        try {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_PAUSED, false);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static void setPaused(Context context, boolean paused) {
        if (context == null) return;
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_PAUSED, paused).apply();
        } catch (RuntimeException ignored) { }
    }

    /** True while the OS reports Lock Task mode (Device Owner lock task or screen pinning). */
    public static boolean isLockTaskActive(Context context) {
        if (context == null) return false;
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(
                    Context.ACTIVITY_SERVICE);
            return manager != null
                    && manager.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * Applies the Device Owner policy: Lock Task allowlist and features, minimal user
     * restrictions and always-on VPN without lockdown. Returns false without Device Owner.
     */
    public static boolean applyPolicy(Context context, List<String> approvedPackages,
                                      boolean remoteAllowed) {
        if (!isDeviceOwner(context)) return false;
        DevicePolicyManager manager = policyManager(context);
        if (manager == null) return false;
        ComponentName admin = adminComponent(context);
        try {
            // Without the system VPN consent always-on VPN cannot establish and, once
            // DISALLOW_CONFIG_VPN is enforced, the consent dialog no longer works.
            if (VpnService.prepare(context) != null) return false;
            List<String> packages = KidsDeviceOwnerPolicy.lockTaskPackages(
                    approvedPackages, context.getPackageName(), remoteAllowed);
            manager.setLockTaskPackages(admin, packages.toArray(new String[0]));
            manager.setLockTaskFeatures(admin, KidsDeviceOwnerPolicy.lockTaskFeatures());
            // Always-on VPN must be configured BEFORE DISALLOW_CONFIG_VPN: when the
            // restriction is newly enforced, DevicePolicyManagerService.clearUserConfiguredVpns()
            // revokes VPN authorization for every package except the admin-configured
            // always-on VPN package (null at that point otherwise) and clears always-on VPN.
            manager.setAlwaysOnVpnPackage(admin, context.getPackageName(),
                    KidsDeviceOwnerPolicy.alwaysOnVpnLockdownEnabled());
            for (String key : KidsDeviceOwnerPolicy.userRestrictions(Build.VERSION.SDK_INT)) {
                manager.addUserRestriction(admin, key);
            }
            return true;
        } catch (Exception error) {
            return false;
        }
    }

    /** Always-on VPN package currently set for this admin, or null when none / not owner. */
    public static String getAlwaysOnVpnPackage(Context context) {
        if (!isDeviceOwner(context)) return null;
        try {
            DevicePolicyManager manager = policyManager(context);
            return manager == null
                    ? null : manager.getAlwaysOnVpnPackage(adminComponent(context));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** Enters Lock Task from foreground KidsHome when KidsHome is Device Owner and not paused. */
    public static boolean startLockTaskIfAllowed(Activity activity) {
        if (activity == null) return false;
        try {
            boolean allowed = KidsDeviceOwnerPolicy.shouldEnterLockTask(
                    isDeviceOwner(activity), isPaused(activity));
            if (!allowed) return false;
            if (!isLockTaskActive(activity)) activity.startLockTask();
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static void stopLockTaskSafely(Activity activity) {
        if (activity == null) return;
        try {
            if (isLockTaskActive(activity)) activity.stopLockTask();
        } catch (RuntimeException ignored) { }
    }

    /**
     * Pause: takes the child screen out of Lock Task and stops the VPN filter while
     * Device Owner and its restrictions stay in place until the parent resumes or deactivates.
     */
    public static void pause(Context context, Activity activity) {
        setPaused(context, true);
        stopLockTaskSafely(activity);
        KidsNetworkGuardService.stop(context);
    }

    /** Resumes the protected mode: clears the pause flag (KidsHome re-enters Lock Task). */
    public static void resume(Context context) {
        setPaused(context, false);
    }

    /**
     * Deactivates Device Owner: stops Lock Task, clears our restrictions, always-on VPN and
     * Lock Task packages, stops the VPN filter and calls clearDeviceOwnerApp.
     * Returns false when not Device Owner or when the system rejected the call.
     */
    public static boolean deactivate(Context context, Activity activity) {
        if (!isDeviceOwner(context)) return false;
        DevicePolicyManager manager = policyManager(context);
        if (manager == null) return false;
        ComponentName admin = adminComponent(context);
        try {
            stopLockTaskSafely(activity);
            for (String key : KidsDeviceOwnerPolicy.userRestrictions(Build.VERSION.SDK_INT)) {
                manager.clearUserRestriction(admin, key);
            }
            manager.setAlwaysOnVpnPackage(admin, null, false);
            manager.setLockTaskPackages(admin, new String[0]);
            KidsNetworkGuardService.stop(context);
            manager.clearDeviceOwnerApp(context.getPackageName());
            setPaused(context, false);
            return true;
        } catch (Exception error) {
            return false;
        }
    }
}

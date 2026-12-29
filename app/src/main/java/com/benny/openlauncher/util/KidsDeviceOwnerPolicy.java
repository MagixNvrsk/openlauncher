package com.benny.openlauncher.util;

import android.app.admin.DevicePolicyManager;
import android.os.Build;
import android.os.UserManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure decision logic for the Device Owner lock-down (stage 4, KIDSHOME_DEVICE_OWNER_SPEC):
 * Lock Task allowlist and features, the minimal user-restriction set and always-on VPN mode.
 */
public final class KidsDeviceOwnerPolicy {
    private KidsDeviceOwnerPolicy() { }

    /**
     * Lock Task features: Home and Keyguard stay enabled (Home returns to KidsHome, the
     * device credential and emergency calls keep working); Overview, notifications and
     * global actions are off.
     */
    public static int lockTaskFeatures() {
        return DevicePolicyManager.LOCK_TASK_FEATURE_HOME
                | DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD;
    }

    /**
     * Packages allowed in Lock Task: KidsHome itself, every approved application and
     * KidsHome Remote only when the parent allowed it explicitly.
     */
    public static List<String> lockTaskPackages(Collection<String> approvedPackages,
                                                String ownPackage,
                                                boolean remoteAllowed) {
        Set<String> packages = new LinkedHashSet<>();
        addPackage(packages, ownPackage);
        if (approvedPackages != null) {
            for (String packageName : approvedPackages) addPackage(packages, packageName);
        }
        if (remoteAllowed) addPackage(packages, KidsNetworkPolicy.KIDS_HOME_REMOTE_PACKAGE);
        List<String> sorted = new ArrayList<>(packages);
        Collections.sort(sorted);
        return sorted;
    }

    private static void addPackage(Set<String> packages, String packageName) {
        if (packageName == null) return;
        String clean = packageName.trim();
        if (clean.length() > 0) packages.add(clean);
    }

    /**
     * Minimal user-restriction set (KIDSHOME_DEVICE_OWNER_SPEC §4.3):
     * apps control and VPN config always, default-apps config on API 34+.
     * Nothing that breaks calls, SMS/MMS, emergency calls or KidsHome itself.
     */
    public static List<String> userRestrictions(int sdkInt) {
        List<String> restrictions = new ArrayList<>();
        restrictions.add(UserManager.DISALLOW_APPS_CONTROL);
        restrictions.add(UserManager.DISALLOW_CONFIG_VPN);
        if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            restrictions.add(UserManager.DISALLOW_CONFIG_DEFAULT_APPS);
        }
        return restrictions;
    }

    /** Variant A: always-on VPN without lockdown (lockdownEnabled=false). */
    public static boolean alwaysOnVpnLockdownEnabled() {
        return false;
    }

    /** KidsHome enters Lock Task itself only when it is Device Owner and not paused. */
    public static boolean shouldEnterLockTask(boolean deviceOwner, boolean paused) {
        return deviceOwner && !paused;
    }
}

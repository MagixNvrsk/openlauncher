package com.benny.openlauncher.util;

import android.app.admin.DevicePolicyManager;
import android.os.UserManager;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class KidsDeviceOwnerPolicyTest {
    private static final String OWN = "com.benny.openlauncher";

    @Test public void lockTaskFeaturesKeepHomeAndKeyguardOnly() {
        int flags = KidsDeviceOwnerPolicy.lockTaskFeatures();
        assertTrue((flags & DevicePolicyManager.LOCK_TASK_FEATURE_HOME) != 0);
        assertTrue((flags & DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD) != 0);
        assertEquals(0, flags & DevicePolicyManager.LOCK_TASK_FEATURE_OVERVIEW);
        assertEquals(0, flags & DevicePolicyManager.LOCK_TASK_FEATURE_NOTIFICATIONS);
        assertEquals(0, flags & DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS);
    }

    @Test public void lockTaskPackagesContainOwnAndApprovedOnly() {
        List<String> packages = KidsDeviceOwnerPolicy.lockTaskPackages(
                Arrays.asList("com.example.game", "com.example.chat", "com.example.game", "  "),
                OWN, false);
        assertEquals(Arrays.asList(OWN, "com.example.chat", "com.example.game"), packages);
        assertFalse(packages.contains(KidsNetworkPolicy.KIDS_HOME_REMOTE_PACKAGE));
    }

    @Test public void remoteIsAddedOnlyWhenExplicitlyAllowed() {
        List<String> without = KidsDeviceOwnerPolicy.lockTaskPackages(
                Collections.singletonList("com.example.game"), OWN, false);
        assertEquals(2, without.size());

        List<String> with = KidsDeviceOwnerPolicy.lockTaskPackages(
                Collections.singletonList("com.example.game"), OWN, true);
        assertTrue(with.contains(KidsNetworkPolicy.KIDS_HOME_REMOTE_PACKAGE));
        assertEquals(3, with.size());
    }

    @Test public void nullAndBlankInputsAreIgnored() {
        List<String> packages = KidsDeviceOwnerPolicy.lockTaskPackages(
                Arrays.asList(null, "", "  "), OWN, false);
        assertEquals(Collections.singletonList(OWN), packages);
        assertEquals(Collections.singletonList(OWN),
                KidsDeviceOwnerPolicy.lockTaskPackages(null, OWN, false));
    }

    @Test public void userRestrictionsGrowWithSdk() {
        List<String> before34 = KidsDeviceOwnerPolicy.userRestrictions(33);
        assertTrue(before34.contains(UserManager.DISALLOW_APPS_CONTROL));
        assertTrue(before34.contains(UserManager.DISALLOW_CONFIG_VPN));
        assertFalse(before34.contains(UserManager.DISALLOW_CONFIG_DEFAULT_APPS));
        assertEquals(2, before34.size());

        List<String> from34 = KidsDeviceOwnerPolicy.userRestrictions(34);
        assertTrue(from34.contains(UserManager.DISALLOW_CONFIG_DEFAULT_APPS));
        assertEquals(3, from34.size());
    }

    @Test public void variantAKeepsLockdownOff() {
        assertFalse(KidsDeviceOwnerPolicy.alwaysOnVpnLockdownEnabled());
    }

    @Test public void lockTaskIsEnteredOnlyForDeviceOwnerNotPaused() {
        assertTrue(KidsDeviceOwnerPolicy.shouldEnterLockTask(true, false));
        assertFalse(KidsDeviceOwnerPolicy.shouldEnterLockTask(true, true));
        assertFalse(KidsDeviceOwnerPolicy.shouldEnterLockTask(false, false));
    }
}

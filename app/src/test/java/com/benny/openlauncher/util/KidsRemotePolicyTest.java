package com.benny.openlauncher.util;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class KidsRemotePolicyTest {
    @Test public void timeModesValidate() {
        assertTrue(KidsRemotePolicy.isValidTimeMode("not_configured"));
        assertTrue(KidsRemotePolicy.isValidTimeMode("unlimited"));
        assertTrue(KidsRemotePolicy.isValidTimeMode("limited"));
        assertFalse(KidsRemotePolicy.isValidTimeMode("bogus"));
        assertFalse(KidsRemotePolicy.isValidTimeMode(null));
    }

    @Test public void unknownTimeModeNormalizesToNotConfigured() {
        assertEquals("not_configured", KidsRemotePolicy.normalizeTimeMode("bogus"));
        assertEquals("not_configured", KidsRemotePolicy.normalizeTimeMode(null));
        assertEquals("unlimited", KidsRemotePolicy.normalizeTimeMode("unlimited"));
    }

    @Test public void onlyConfiguredAppsAreVisible() {
        assertFalse(KidsRemotePolicy.isAppVisible("not_configured"));
        assertFalse(KidsRemotePolicy.isAppVisible(null));
        assertTrue(KidsRemotePolicy.isAppVisible("unlimited"));
        assertTrue(KidsRemotePolicy.isAppVisible("limited"));
    }

    @Test public void syncIntervalPresetsAreValidated() {
        assertEquals(Arrays.asList(15, 30, 60, 120, 240),
                KidsRemotePolicy.SYNC_INTERVAL_PRESETS);
        assertTrue(KidsRemotePolicy.isValidSyncIntervalMinutes(15));
        assertTrue(KidsRemotePolicy.isValidSyncIntervalMinutes(240));
        assertFalse(KidsRemotePolicy.isValidSyncIntervalMinutes(10));
        assertFalse(KidsRemotePolicy.isValidSyncIntervalMinutes(45));
        assertEquals(15, KidsRemotePolicy.normalizeSyncIntervalMinutes(0));
        assertEquals(15, KidsRemotePolicy.normalizeSyncIntervalMinutes(999));
        assertEquals(60, KidsRemotePolicy.normalizeSyncIntervalMinutes(60));
    }

    @Test public void dailyMinutesMustBePositive() {
        assertTrue(KidsRemotePolicy.isValidDailyMinutes(1));
        assertFalse(KidsRemotePolicy.isValidDailyMinutes(0));
        assertFalse(KidsRemotePolicy.isValidDailyMinutes(-5));
    }

    @Test public void globalOfflineSwitchAllowsNothing() {
        assertTrue(KidsRemotePolicy.onlineAllowedPackages(false,
                Arrays.asList("com.example.game", "com.example.chat")).isEmpty());
        assertEquals(Arrays.asList("com.example.chat", "com.example.game"),
                KidsRemotePolicy.onlineAllowedPackages(true,
                        Arrays.asList("com.example.game", "com.example.chat", "com.example.game")));
        assertTrue(KidsRemotePolicy.onlineAllowedPackages(true, null).isEmpty());
    }

    @Test public void appDailyMinutesFollowTimeMode() {
        assertEquals(45, KidsRemotePolicy.effectiveAppDailyMinutes("limited", 45));
        assertEquals(0, KidsRemotePolicy.effectiveAppDailyMinutes("unlimited", 45));
        assertEquals(0, KidsRemotePolicy.effectiveAppDailyMinutes("not_configured", 45));
        assertEquals(0, KidsRemotePolicy.effectiveAppDailyMinutes("limited", 0));
    }

    @Test public void unlimitedCancelsIndividualAndGroupDailyLimits() {
        assertTrue(KidsRemotePolicy.cancelsAppAndGroupDailyLimits("unlimited"));
        assertFalse(KidsRemotePolicy.cancelsAppAndGroupDailyLimits("limited"));
        assertFalse(KidsRemotePolicy.cancelsAppAndGroupDailyLimits("not_configured"));
    }

    @Test public void limitedModeBuildsAppLimitWithApprovedExtraTime() {
        KidsTimeLimitPolicy.Limit limit = KidsRemotePolicy.appLimitForMode("com.example.game/com.example.game.Main",
                "limited", 30, null, 5);
        assertEquals("app", limit.scopeType);
        assertEquals("com.example.game/com.example.game.Main", limit.scopeId);
        assertEquals(35, limit.dailyMinutes);
        assertFalse(limit.hasSchedule);
        assertTrue(KidsRemotePolicy.appLimitForMode("com.example.game/com.example.game.Main",
                "limited", 0, null, 0) == null);
    }

    @Test public void unlimitedModeKeepsOnlyScheduleFromLegacyAppRow() {
        KidsTimeLimitPolicy.Limit withSchedule = new KidsTimeLimitPolicy.Limit("app",
                "com.example.game/com.example.game.Main", 90, 540, 1200, 0x1f);
        KidsTimeLimitPolicy.Limit stripped = KidsRemotePolicy.appLimitForMode(
                "com.example.game/com.example.game.Main", "unlimited", 0, withSchedule, 0);
        assertEquals(0, stripped.dailyMinutes);
        assertTrue(stripped.hasSchedule);
        assertEquals(540, stripped.startMinute);
        assertEquals(1200, stripped.endMinute);
        assertEquals(0x1f, stripped.daysMask);

        KidsTimeLimitPolicy.Limit noSchedule = new KidsTimeLimitPolicy.Limit("app",
                "com.example.game/com.example.game.Main", 90);
        assertTrue(KidsRemotePolicy.appLimitForMode("com.example.game/com.example.game.Main",
                "unlimited", 0, noSchedule, 0) == null);
    }

    @Test public void notConfiguredModeHasNoAppLimit() {
        KidsTimeLimitPolicy.Limit legacy = new KidsTimeLimitPolicy.Limit("app",
                "com.example.game/com.example.game.Main", 30);
        assertTrue(KidsRemotePolicy.appLimitForMode("com.example.game/com.example.game.Main",
                "not_configured", 30, legacy, 10) == null);
    }

    @Test public void groupLimitLosesDailyQuotaOnlyInUnlimitedMode() {
        KidsTimeLimitPolicy.Limit group = new KidsTimeLimitPolicy.Limit("group", "1", 120);
        assertTrue(KidsRemotePolicy.groupLimitForMode("unlimited", group) == null);

        KidsTimeLimitPolicy.Limit groupSchedule = new KidsTimeLimitPolicy.Limit("group", "1",
                120, 540, 1200, 0x7f);
        KidsTimeLimitPolicy.Limit kept = KidsRemotePolicy.groupLimitForMode("unlimited", groupSchedule);
        assertEquals(0, kept.dailyMinutes);
        assertTrue(kept.hasSchedule);
        assertEquals(540, kept.startMinute);
        assertEquals(1200, kept.endMinute);
        assertEquals(0x7f, kept.daysMask);

        assertEquals(120, KidsRemotePolicy.groupLimitForMode("limited", group).dailyMinutes);
        assertTrue(KidsRemotePolicy.groupLimitForMode("limited", null) == null);
    }
}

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
}

package com.benny.openlauncher.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class KidsSyncPolicyTest {
    @Test public void clientUuidIsValidAndMatchesServerPattern() {
        String uuid = KidsSyncPolicy.newClientUuid();
        assertTrue(KidsSyncPolicy.isValidClientUuid(uuid));
        assertNotEquals(uuid, KidsSyncPolicy.newClientUuid());
        assertFalse(KidsSyncPolicy.isValidClientUuid("abc"));
        assertFalse(KidsSyncPolicy.isValidClientUuid("bad uuid with spaces"));
        assertFalse(KidsSyncPolicy.isValidClientUuid(null));
        assertTrue(KidsSyncPolicy.isValidClientUuid("req_1:ok-2.a"));
    }

    @Test public void pairingCodeRequiresEightDigits() {
        assertTrue(KidsSyncPolicy.isValidPairingCode("12345678"));
        assertTrue(KidsSyncPolicy.isValidPairingCode(" 12345678 "));
        assertFalse(KidsSyncPolicy.isValidPairingCode("1234567"));
        assertFalse(KidsSyncPolicy.isValidPairingCode("123456789"));
        assertFalse(KidsSyncPolicy.isValidPairingCode("1234567a"));
        assertFalse(KidsSyncPolicy.isValidPairingCode(null));
        assertEquals("12345678", KidsSyncPolicy.normalizePairingCode(" 12345678 "));
        assertEquals("", KidsSyncPolicy.normalizePairingCode(null));
    }

    @Test public void scopeMappingForServerPayload() {
        assertEquals("com.android.camera",
                KidsSyncPolicy.packageForScope("app", "com.android.camera/com.android.camera.Camera"));
        assertEquals("com.android.camera.Camera",
                KidsSyncPolicy.activityForScope("app", "com.android.camera/com.android.camera.Camera"));
        assertEquals("com.android.camera", KidsSyncPolicy.packageForScope("app", "com.android.camera"));
        assertEquals("", KidsSyncPolicy.activityForScope("app", "com.android.camera"));
        assertEquals("group:7", KidsSyncPolicy.packageForScope("group", "7"));
        assertEquals("", KidsSyncPolicy.activityForScope("group", "7"));
        assertEquals("total", KidsSyncPolicy.packageForScope("total", "all"));
        assertEquals("", KidsSyncPolicy.activityForScope("total", "all"));
        assertEquals("total", KidsSyncPolicy.packageForScope(null, null));
        assertTrue(KidsSyncPolicy.messageForScope("app",
                "com.android.camera/com.android.camera.Camera", "2026-12-30").length() <= 500);
        StringBuilder longId = new StringBuilder();
        for (int i = 0; i < 600; i++) longId.append('x');
        assertEquals(500, KidsSyncPolicy.messageForScope("app", longId.toString(), "2026-12-30").length());
    }

    @Test public void serverDecisionsMapToLocalStatus() {
        assertEquals("approved", KidsSyncPolicy.localStatusForDecision("approved"));
        assertEquals("denied", KidsSyncPolicy.localStatusForDecision("rejected"));
        assertNull(KidsSyncPolicy.localStatusForDecision("pending"));
        assertNull(KidsSyncPolicy.localStatusForDecision("bogus"));
        assertNull(KidsSyncPolicy.localStatusForDecision(null));
    }

    @Test public void grantedMinutesFallBackToRequested() {
        assertEquals(15, KidsSyncPolicy.effectiveGrantedMinutes(15, 30));
        assertEquals(30, KidsSyncPolicy.effectiveGrantedMinutes(0, 30));
        assertEquals(30, KidsSyncPolicy.effectiveGrantedMinutes(-5, 30));
        assertEquals(0, KidsSyncPolicy.effectiveGrantedMinutes(0, 0));
    }

    @Test public void pollingWindowIsTenMinutesAfterRequest() {
        long created = 1_800_000_000_000L;
        assertFalse(KidsSyncPolicy.isPollingWindowOpen(0L, created));
        assertTrue(KidsSyncPolicy.isPollingWindowOpen(created, created));
        assertTrue(KidsSyncPolicy.isPollingWindowOpen(created, created + 599_999L));
        assertFalse(KidsSyncPolicy.isPollingWindowOpen(created, created + 600_000L));
        assertFalse(KidsSyncPolicy.isPollingWindowOpen(created, created - 1L));
    }
}

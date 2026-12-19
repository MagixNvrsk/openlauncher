package com.benny.openlauncher.util;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class KidsCommunicationPolicyTest {
    private final List<String> allowed = Arrays.asList("+7 (900) 123-45-67", "12345");
    private final List<String> blocked = Arrays.asList("8 900 555 44 33", "999");

    @Test public void digitsOnlyStripsFormatting() {
        assertEquals("79001234567", KidsCommunicationPolicy.digitsOnly("+7 (900) 123-45-67"));
        assertEquals("", KidsCommunicationPolicy.digitsOnly(null));
    }

    @Test public void sameNumberMatchesFormattingAndCountryPrefix() {
        assertTrue(KidsCommunicationPolicy.sameNumber("+7 900 123-45-67", "89001234567"));
        assertTrue(KidsCommunicationPolicy.sameNumber("9001234567", "+7 900 123 45 67"));
        assertTrue(KidsCommunicationPolicy.sameNumber("123-45", "12345"));
        assertFalse(KidsCommunicationPolicy.sameNumber("12345", "12346"));
    }

    @Test public void shortOrEmptyNumbersNeverMatch() {
        assertFalse(KidsCommunicationPolicy.sameNumber("", "12345"));
        assertFalse(KidsCommunicationPolicy.sameNumber("12", "12"));
        assertFalse(KidsCommunicationPolicy.isValidNumber(" 12 "));
    }

    @Test public void allowlistModeAllowsOnlyListedNumbers() {
        assertTrue(KidsCommunicationPolicy.isAllowed("89001234567",
                KidsCommunicationPolicy.MODE_ALLOWLIST, allowed, blocked));
        assertFalse(KidsCommunicationPolicy.isAllowed("+7 900 555-44-33",
                KidsCommunicationPolicy.MODE_ALLOWLIST, allowed, blocked));
        assertFalse(KidsCommunicationPolicy.isAllowed("+7 900 777-77-77",
                KidsCommunicationPolicy.MODE_ALLOWLIST, allowed, blocked));
    }

    @Test public void blocklistModeBlocksOnlyBlockedNumbers() {
        assertFalse(KidsCommunicationPolicy.isAllowed("+7 900 555 44 33",
                KidsCommunicationPolicy.MODE_BLOCKLIST, allowed, blocked));
        assertTrue(KidsCommunicationPolicy.isAllowed("+7 900 777-77-77",
                KidsCommunicationPolicy.MODE_BLOCKLIST, allowed, blocked));
        assertTrue(KidsCommunicationPolicy.isAllowed("55555",
                KidsCommunicationPolicy.MODE_BLOCKLIST, Collections.emptyList(), blocked));
    }

    @Test public void unknownNumberIsRejectedInAllowlistAndAllowedInBlocklist() {
        assertFalse(KidsCommunicationPolicy.isAllowed(null,
                KidsCommunicationPolicy.MODE_ALLOWLIST, allowed, blocked));
        assertTrue(KidsCommunicationPolicy.isAllowed(null,
                KidsCommunicationPolicy.MODE_BLOCKLIST, allowed, blocked));
        assertFalse(KidsCommunicationPolicy.isAllowed("private",
                KidsCommunicationPolicy.MODE_ALLOWLIST, allowed, blocked));
        assertTrue(KidsCommunicationPolicy.isAllowed("private",
                KidsCommunicationPolicy.MODE_BLOCKLIST, allowed, blocked));
    }

    @Test public void invalidModeFallsBackToAllowlist() {
        assertEquals(KidsCommunicationPolicy.MODE_ALLOWLIST,
                KidsCommunicationPolicy.normalizeMode(99));
        assertFalse(KidsCommunicationPolicy.isAllowed("+7 900 777-77-77", 99,
                allowed, blocked));
    }

    @Test public void conversationKeyUsesLastTenDigits() {
        assertEquals("9001234567",
                KidsCommunicationPolicy.conversationKey("+7 (900) 123-45-67"));
        assertEquals("12345", KidsCommunicationPolicy.conversationKey("12345"));
        assertEquals("", KidsCommunicationPolicy.conversationKey(null));
    }
}

package com.benny.openlauncher.util;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class KidsNetworkPolicyTest {
    private static final String OWN_PACKAGE = "com.benny.openlauncher";

    @Test public void systemExceptionsContainRequiredPackages() {
        assertTrue(KidsNetworkPolicy.isSystemException("com.android.systemui"));
        assertTrue(KidsNetworkPolicy.isSystemException("com.android.phone"));
        assertTrue(KidsNetworkPolicy.isSystemException("com.android.messaging"));
        assertTrue(KidsNetworkPolicy.isSystemException("com.android.mms"));
        assertTrue(KidsNetworkPolicy.isSystemException("com.google.android.gms"));
        assertTrue(KidsNetworkPolicy.isSystemException("com.android.providers.downloads"));
        assertFalse(KidsNetworkPolicy.isSystemException("com.example.game"));
        assertFalse(KidsNetworkPolicy.isSystemException(null));
    }

    @Test public void defaultPolicyBlocksAllUserAppsExceptOwnAndRemote() {
        List<String> userApps = Arrays.asList("com.example.game", "com.example.chat",
                OWN_PACKAGE, KidsNetworkPolicy.KIDS_HOME_REMOTE_PACKAGE);
        List<String> blocked = KidsNetworkPolicy.selectBlockedPackages(userApps,
                Collections.<String>emptyList(), OWN_PACKAGE);
        assertEquals(Arrays.asList("com.example.chat", "com.example.game"), blocked);
    }

    @Test public void allowedOnlineAppsAreNotBlocked() {
        List<String> userApps = Arrays.asList("com.example.game", "com.example.chat");
        List<String> blocked = KidsNetworkPolicy.selectBlockedPackages(userApps,
                Collections.singletonList("com.example.game"), OWN_PACKAGE);
        assertEquals(Collections.singletonList("com.example.chat"), blocked);
    }

    @Test public void duplicatesAndNullsAreIgnored() {
        List<String> userApps = Arrays.asList("com.example.game", "com.example.game", null, "", "  ");
        List<String> blocked = KidsNetworkPolicy.selectBlockedPackages(userApps,
                null, OWN_PACKAGE);
        assertEquals(Collections.singletonList("com.example.game"), blocked);
    }

    @Test public void emptyInputGivesEmptyResult() {
        assertTrue(KidsNetworkPolicy.selectBlockedPackages(null, null, OWN_PACKAGE).isEmpty());
        assertTrue(KidsNetworkPolicy.selectBlockedPackages(Collections.<String>emptyList(),
                Collections.<String>emptyList(), OWN_PACKAGE).isEmpty());
    }
}

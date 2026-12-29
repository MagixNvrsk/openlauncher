package com.benny.openlauncher.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure decision logic for the local VPN guard ({@code KidsNetworkGuardService}).
 *
 * <p>Online functions are disabled by default: every launchable user application is
 * routed into the empty blocking tunnel unless it is a system exception, KidsHome itself,
 * KidsHome Remote, or explicitly allowed to use the internet.</p>
 */
public final class KidsNetworkPolicy {
    /** Package name of KidsHome Remote (separate AGPL-3.0 application). */
    public static final String KIDS_HOME_REMOTE_PACKAGE = "com.benny.openlauncher.remote";

    /**
     * Built-in system exceptions (constant, covered by unit tests): SystemUI, telephony,
     * SMS/MMS, Play Services, system downloads/updates and the Android system package.
     * These packages never enter the blocking tunnel so calls, SMS/MMS and the OS keep
     * working, including emergency calls.
     */
    private static final Set<String> SYSTEM_EXCEPTIONS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "com.android.systemui",
                    "android",
                    "com.android.phone",
                    "com.android.server.telecom",
                    "com.android.dialer",
                    "com.android.mms",
                    "com.android.messaging",
                    "com.android.providers.telephony",
                    "com.google.android.gms",
                    "com.google.android.gsf",
                    "com.android.vending",
                    "com.android.providers.downloads",
                    "com.android.providers.downloads.ui"
            )));

    private KidsNetworkPolicy() { }

    public static Set<String> systemExceptions() {
        return SYSTEM_EXCEPTIONS;
    }

    public static boolean isSystemException(String packageName) {
        return packageName != null && SYSTEM_EXCEPTIONS.contains(packageName);
    }

    /**
     * Returns the packages that must be routed into the blocking tunnel.
     *
     * @param userLaunchablePackages launchable user (non-system) applications
     * @param allowedOnlinePackages  packages allowed to use the internet (online access on);
     *                              may be {@code null} or empty — nothing is allowed by default
     * @param ownPackage             package name of KidsHome itself
     * @return sorted list without duplicates
     */
    public static List<String> selectBlockedPackages(Collection<String> userLaunchablePackages,
                                                     Collection<String> allowedOnlinePackages,
                                                     String ownPackage) {
        Set<String> blocked = new HashSet<>();
        if (userLaunchablePackages != null) {
            for (String packageName : userLaunchablePackages) {
                if (packageName == null) continue;
                String clean = packageName.trim();
                if (clean.length() == 0) continue;
                if (clean.equals(ownPackage)) continue;
                if (KIDS_HOME_REMOTE_PACKAGE.equals(clean)) continue;
                if (isSystemException(clean)) continue;
                if (allowedOnlinePackages != null && allowedOnlinePackages.contains(clean)) continue;
                blocked.add(clean);
            }
        }
        List<String> result = new ArrayList<>(blocked);
        Collections.sort(result);
        return result;
    }
}

package com.benny.openlauncher.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Resolves which approved app components apply to a foreground usage event.
 * An exact package/activity match wins. When Android reports an inner activity
 * instead of the approved launcher component, every approved component of the
 * same package is returned so group and app limits still apply.
 * Pure Java so the resolution rules can be unit tested without Android.
 */
public final class KidsQuotaScopeResolver {
    private KidsQuotaScopeResolver() { }

    public static List<String> resolveApprovedComponents(String packageName, String className,
                                                         List<String> approvedComponentsForPackage) {
        if (packageName == null || packageName.length() == 0
                || packageName.indexOf('/') >= 0
                || approvedComponentsForPackage == null || approvedComponentsForPackage.isEmpty()) {
            return Collections.emptyList();
        }
        if (className != null && className.length() > 0) {
            String exact = packageName + "/" + className;
            for (String component : approvedComponentsForPackage) {
                if (exact.equals(component)) return Collections.singletonList(component);
            }
        }
        List<String> matches = new ArrayList<>();
        String prefix = packageName + "/";
        for (String component : approvedComponentsForPackage) {
            if (component == null || !component.startsWith(prefix)) continue;
            String activity = component.substring(prefix.length());
            if (activity.length() > 0 && activity.indexOf('/') < 0) matches.add(component);
        }
        return matches;
    }
}

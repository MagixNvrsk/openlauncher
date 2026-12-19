package com.benny.openlauncher.util;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class KidsQuotaScopeResolverTest {
    @Test public void exactComponentWinsEvenWhenOtherComponentsSharePackage() {
        List<String> approved = Arrays.asList(
                "com.example.app/.MainActivity",
                "com.example.app/.SecondActivity");
        List<String> result = KidsQuotaScopeResolver.resolveApprovedComponents(
                "com.example.app", ".SecondActivity", approved);
        assertEquals(Collections.singletonList("com.example.app/.SecondActivity"), result);
    }

    @Test public void innerActivityFallsBackToPackageComponents() {
        List<String> approved = Collections.singletonList(
                "com.example.app/.MainActivity");
        List<String> result = KidsQuotaScopeResolver.resolveApprovedComponents(
                "com.example.app", "com.example.app.SettingsActivity", approved);
        assertEquals(approved, result);
    }

    @Test public void ambiguousMultiActivityAppReturnsAllApprovedComponents() {
        List<String> approved = Arrays.asList(
                "com.example.app/.MainActivity",
                "com.example.app/.SecondActivity",
                "com.other.app/.MainActivity");
        List<String> result = KidsQuotaScopeResolver.resolveApprovedComponents(
                "com.example.app", "com.example.app.InnerActivity", approved);
        assertEquals(Arrays.asList(
                "com.example.app/.MainActivity",
                "com.example.app/.SecondActivity"), result);
    }

    @Test public void unmappedPackageReturnsNoScope() {
        List<String> approved = Collections.singletonList(
                "com.example.app/.MainActivity");
        List<String> result = KidsQuotaScopeResolver.resolveApprovedComponents(
                "com.unapproved.app", "com.unapproved.app.MainActivity", approved);
        assertTrue(result.isEmpty());
    }

    @Test public void missingForegroundClassUsesPackageFallback() {
        List<String> approved = Collections.singletonList(
                "com.example.app/.MainActivity");
        List<String> result = KidsQuotaScopeResolver.resolveApprovedComponents(
                "com.example.app", null, approved);
        assertEquals(approved, result);
    }

    @Test public void packagePrefixDoesNotMatchDifferentPackage() {
        List<String> approved = Collections.singletonList(
                "com.example.app/.MainActivity");
        List<String> result = KidsQuotaScopeResolver.resolveApprovedComponents(
                "com.example", "com.example.MainActivity", approved);
        assertTrue(result.isEmpty());
    }

    @Test public void malformedOrEmptyInputsReturnNoScope() {
        List<String> approved = new ArrayList<>(Collections.singletonList(
                "com.example.app/.MainActivity"));
        assertTrue(KidsQuotaScopeResolver.resolveApprovedComponents(
                null, ".MainActivity", approved).isEmpty());
        assertTrue(KidsQuotaScopeResolver.resolveApprovedComponents(
                "com/example", ".MainActivity", approved).isEmpty());
        assertTrue(KidsQuotaScopeResolver.resolveApprovedComponents(
                "com.example.app", ".MainActivity", null).isEmpty());
        assertTrue(KidsQuotaScopeResolver.resolveApprovedComponents(
                "com.example.app", ".MainActivity",
                Collections.<String>emptyList()).isEmpty());
    }
}

package com.benny.openlauncher.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class KidsTimeLimitPolicyTest {
    @Test public void noLimitsMeansUnlimited() {
        KidsTimeLimitPolicy.Decision d = KidsTimeLimitPolicy.evaluate(0, null, 0, null, 0, null);
        assertTrue(d.allowed);
        assertEquals(Integer.MAX_VALUE, d.remainingSeconds);
    }

    @Test public void totalLimitHasPriorityWhenItIsTheTightest() {
        KidsTimeLimitPolicy.Decision d = KidsTimeLimitPolicy.evaluate(
                29 * 60, new KidsTimeLimitPolicy.Limit("total", "day", 30),
                0, new KidsTimeLimitPolicy.Limit("group", "games", 90), 0, null);
        assertTrue(d.allowed);
        assertEquals(60, d.remainingSeconds);
        assertEquals("total", d.blockingScope);
    }

    @Test public void appLimitOverridesGroupLimit() {
        KidsTimeLimitPolicy.Decision d = KidsTimeLimitPolicy.evaluate(
                0, null, 89 * 60, new KidsTimeLimitPolicy.Limit("group", "games", 90),
                9 * 60, new KidsTimeLimitPolicy.Limit("app", "com.game", 10));
        assertTrue(d.allowed);
        assertEquals(60, d.remainingSeconds);
        assertEquals("app", d.blockingScope);
    }

    @Test public void totalLimitStillAppliesAlongsideAppOverride() {
        KidsTimeLimitPolicy.Decision d = KidsTimeLimitPolicy.evaluate(
                60 * 60, new KidsTimeLimitPolicy.Limit("total", "day", 60),
                0, new KidsTimeLimitPolicy.Limit("group", "games", 90),
                0, new KidsTimeLimitPolicy.Limit("app", "com.game", 120));
        assertFalse(d.allowed);
        assertEquals(0, d.remainingSeconds);
        assertEquals("total", d.blockingScope);
    }

    @Test public void overnightScheduleUsesStartDayForEarlyMorning() {
        KidsTimeLimitPolicy.Limit l = new KidsTimeLimitPolicy.Limit("group", "games", 60,
                22 * 60, 6 * 60, 1); // Monday 22:00 through Tuesday 06:00
        assertTrue(l.isScheduledAt(0, 23 * 60));
        assertTrue(l.isScheduledAt(1, 5 * 60));
        assertFalse(l.isScheduledAt(1, 7 * 60));
        assertFalse(l.isScheduledAt(2, 5 * 60));
    }

    @Test public void scheduleHonorsSelectedDays() {
        KidsTimeLimitPolicy.Limit l = new KidsTimeLimitPolicy.Limit("group", "games", 60,
                9 * 60, 17 * 60, 1 << 4); // Friday
        assertTrue(l.isScheduledAt(4, 12 * 60));
        assertFalse(l.isScheduledAt(3, 12 * 60));
        assertFalse(l.isScheduledAt(4, 17 * 60));
    }
    @Test public void legacyEvaluateOverloadDoesNotApplyClockWindows() {
        KidsTimeLimitPolicy.Limit window = new KidsTimeLimitPolicy.Limit(
                "group", "learning", 0, 9 * 60, 17 * 60, 0x7f);
        KidsTimeLimitPolicy.Decision decision = KidsTimeLimitPolicy.evaluate(
                0, null, 0, window, 0, null);
        assertTrue(decision.allowed);
    }

    @Test public void scheduleOnlyLimitBlocksOutsideItsWindow() {
        KidsTimeLimitPolicy.Limit window = new KidsTimeLimitPolicy.Limit(
                "group", "learning", 0, 9 * 60, 17 * 60, 0x7f);
        KidsTimeLimitPolicy.Decision inside = KidsTimeLimitPolicy.evaluate(
                0, null, 0, window, 0, null, 2, 12 * 60);
        KidsTimeLimitPolicy.Decision outside = KidsTimeLimitPolicy.evaluate(
                0, null, 0, window, 0, null, 2, 18 * 60);
        assertTrue(inside.allowed);
        assertFalse(outside.allowed);
        assertEquals("group", outside.blockingScope);
    }

    @Test public void totalScheduleHasPriorityOverGroupSchedule() {
        KidsTimeLimitPolicy.Limit total = new KidsTimeLimitPolicy.Limit(
                "total", "all", 0, 8 * 60, 20 * 60, 0x7f);
        KidsTimeLimitPolicy.Limit group = new KidsTimeLimitPolicy.Limit(
                "group", "games", 0, 10 * 60, 18 * 60, 0x7f);
        KidsTimeLimitPolicy.Decision decision = KidsTimeLimitPolicy.evaluate(
                0, total, 0, group, 0, null, 1, 21 * 60);
        assertFalse(decision.allowed);
        assertEquals("total", decision.blockingScope);
    }

    @Test public void appScheduleOverridesGroupSchedule() {
        KidsTimeLimitPolicy.Limit group = new KidsTimeLimitPolicy.Limit(
                "group", "games", 0, 9 * 60, 17 * 60, 0x7f);
        KidsTimeLimitPolicy.Limit app = new KidsTimeLimitPolicy.Limit(
                "app", "com.game/Main", 0, 12 * 60, 20 * 60, 0x7f);
        KidsTimeLimitPolicy.Decision decision = KidsTimeLimitPolicy.evaluate(
                0, null, 0, group, 0, app, 1, 19 * 60);
        assertTrue(decision.allowed);
    }

    @Test public void appScheduleBlocksOutsideItsWindowEvenWhenGroupIsOpen() {
        KidsTimeLimitPolicy.Limit group = new KidsTimeLimitPolicy.Limit(
                "group", "games", 0, 9 * 60, 17 * 60, 0x7f);
        KidsTimeLimitPolicy.Limit app = new KidsTimeLimitPolicy.Limit(
                "app", "com.game/Main", 0, 12 * 60, 20 * 60, 0x7f);
        KidsTimeLimitPolicy.Decision decision = KidsTimeLimitPolicy.evaluate(
                0, null, 0, group, 0, app, 1, 11 * 60);
        assertFalse(decision.allowed);
        assertEquals("app", decision.blockingScope);
        assertEquals("com.game/Main", decision.blockingScopeId);
    }

    @Test public void appDailyLimitDoesNotDisableGroupSchedule() {
        KidsTimeLimitPolicy.Limit group = new KidsTimeLimitPolicy.Limit(
                "group", "games", 0, 9 * 60, 17 * 60, 0x7f);
        KidsTimeLimitPolicy.Limit app = new KidsTimeLimitPolicy.Limit(
                "app", "com.game/Main", 10);
        KidsTimeLimitPolicy.Decision decision = KidsTimeLimitPolicy.evaluate(
                0, null, 0, group, 0, app, 1, 18 * 60);
        assertFalse(decision.allowed);
        assertEquals("group", decision.blockingScope);
        assertEquals("games", decision.blockingScopeId);
    }

    @Test public void scheduleOnlyAppDoesNotDisableGroupDailyLimit() {
        KidsTimeLimitPolicy.Limit group = new KidsTimeLimitPolicy.Limit(
                "group", "games", 60);
        KidsTimeLimitPolicy.Limit app = new KidsTimeLimitPolicy.Limit(
                "app", "com.game/Main", 0, 12 * 60, 20 * 60, 0x7f);
        KidsTimeLimitPolicy.Decision decision = KidsTimeLimitPolicy.evaluate(
                0, null, 60 * 60, group, 0, app, 1, 13 * 60);
        assertFalse(decision.allowed);
        assertEquals("group", decision.blockingScope);
        assertEquals("games", decision.blockingScopeId);
    }

    @Test public void appDailyLimitStillOverridesGroupDailyLimitWithGroupScheduleOpen() {
        KidsTimeLimitPolicy.Limit group = new KidsTimeLimitPolicy.Limit(
                "group", "games", 60, 9 * 60, 17 * 60, 0x7f);
        KidsTimeLimitPolicy.Limit app = new KidsTimeLimitPolicy.Limit(
                "app", "com.game/Main", 10);
        KidsTimeLimitPolicy.Decision decision = KidsTimeLimitPolicy.evaluate(
                0, null, 20 * 60, group, 5 * 60, app, 1, 13 * 60);
        assertTrue(decision.allowed);
        assertEquals("app", decision.blockingScope);
        assertEquals(5 * 60, decision.remainingSeconds);
    }

}

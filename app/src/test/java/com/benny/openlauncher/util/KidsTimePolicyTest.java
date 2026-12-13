package com.benny.openlauncher.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class KidsTimePolicyTest {
    @Test public void totalLimitHasPriorityOverGroupAndApp() {
        KidsTimePolicy.Decision result = KidsTimePolicy.evaluate(
                new KidsTimePolicy.Limit(30, ""), 1800,
                new KidsTimePolicy.Limit(20, ""), 1200,
                new KidsTimePolicy.Limit(10, ""), 600, 600);
        assertTrue(result.blocked);
        assertEquals("total", result.scope);
    }

    @Test public void groupLimitAppliesBeforeIndividualLimit() {
        KidsTimePolicy.Decision result = KidsTimePolicy.evaluate(
                new KidsTimePolicy.Limit(60, ""), 100,
                new KidsTimePolicy.Limit(20, ""), 1200,
                new KidsTimePolicy.Limit(10, ""), 600, 600);
        assertTrue(result.blocked);
        assertEquals("group", result.scope);
    }

    @Test public void individualLimitOverridesOnlyAfterBroaderLimits() {
        KidsTimePolicy.Decision result = KidsTimePolicy.evaluate(
                new KidsTimePolicy.Limit(60, ""), 100,
                new KidsTimePolicy.Limit(30, ""), 100,
                new KidsTimePolicy.Limit(10, ""), 600, 600);
        assertTrue(result.blocked);
        assertEquals("app", result.scope);
    }

    @Test public void limitIsNotExhaustedBeforeThreshold() {
        assertFalse(KidsTimePolicy.evaluate(new KidsTimePolicy.Limit(15, ""), 899,
                null, 0, null, 0, 500).blocked);
    }

    @Test public void scheduleSupportsNormalAndOvernightWindows() {
        assertTrue(KidsTimePolicy.isAllowedBySchedule("16:00-19:00", 16 * 60));
        assertFalse(KidsTimePolicy.isAllowedBySchedule("16:00-19:00", 19 * 60));
        assertTrue(KidsTimePolicy.isAllowedBySchedule("22:00-07:00", 23 * 60));
        assertTrue(KidsTimePolicy.isAllowedBySchedule("22:00-07:00", 6 * 60));
        assertFalse(KidsTimePolicy.isAllowedBySchedule("22:00-07:00", 12 * 60));
    }

    @Test public void scheduleBlocksEvenWhenDailyQuotaIsUnlimited() {
        KidsTimePolicy.Decision result = KidsTimePolicy.evaluate(
                new KidsTimePolicy.Limit(0, "09:00-17:00"), 0,
                null, 0, null, 0, 18 * 60);
        assertTrue(result.blocked);
        assertEquals("total", result.scope);
    }

    @Test public void invalidScheduleFailsClosedAndEmptyMeansAllDay() {
        assertFalse(KidsTimePolicy.isAllowedBySchedule("bad", 600));
        assertTrue(KidsTimePolicy.isAllowedBySchedule("", 600));
    }
}

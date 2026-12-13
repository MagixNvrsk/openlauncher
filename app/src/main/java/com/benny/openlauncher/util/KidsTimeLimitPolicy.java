package com.benny.openlauncher.util;

/**
 * Pure time-limit calculation shared by the launcher and its tests.
 * An app-specific limit replaces its group limit; the total daily limit
 * remains an independent ceiling and always has higher blocking priority.
 */
public final class KidsTimeLimitPolicy {
    private KidsTimeLimitPolicy() { }

    public static final class Limit {
        public final String scopeType;
        public final String scopeId;
        public final int dailyMinutes;
        public final int startMinute;
        public final int endMinute;
        public final int daysMask;
        public final boolean hasSchedule;

        public Limit(String scopeType, String scopeId, int dailyMinutes) {
            this(scopeType, scopeId, dailyMinutes, 0, 0, 0x7f, false);
        }

        public Limit(String scopeType, String scopeId, int dailyMinutes,
                     int startMinute, int endMinute, int daysMask) {
            this(scopeType, scopeId, dailyMinutes, startMinute, endMinute, daysMask, true);
        }

        private Limit(String scopeType, String scopeId, int dailyMinutes,
                      int startMinute, int endMinute, int daysMask, boolean hasSchedule) {
            this.scopeType = scopeType;
            this.scopeId = scopeId;
            this.dailyMinutes = Math.max(0, dailyMinutes);
            this.startMinute = startMinute;
            this.endMinute = endMinute;
            this.daysMask = daysMask & 0x7f;
            this.hasSchedule = hasSchedule;
        }

        public boolean isEnabled() { return dailyMinutes > 0 || hasSchedule; }

        /** Monday is bit 0, Sunday is bit 6. */
        public boolean isScheduledAt(int dayOfWeekMondayZero, int minuteOfDay) {
            if (!hasSchedule) return true;
            if (dayOfWeekMondayZero < 0 || dayOfWeekMondayZero > 6
                    || minuteOfDay < 0 || minuteOfDay >= 1440) return false;
            if (startMinute < 0 || startMinute >= 1440
                    || endMinute < 0 || endMinute >= 1440 || daysMask == 0) return false;
            if (startMinute == endMinute) {
                return (daysMask & (1 << dayOfWeekMondayZero)) != 0;
            }
            if (startMinute < endMinute) {
                return (daysMask & (1 << dayOfWeekMondayZero)) != 0
                        && minuteOfDay >= startMinute && minuteOfDay < endMinute;
            }
            // The after-midnight tail belongs to the previous day's window.
            if (minuteOfDay < endMinute) {
                int previousDay = (dayOfWeekMondayZero + 6) % 7;
                return (daysMask & (1 << previousDay)) != 0;
            }
            return minuteOfDay >= startMinute
                    && (daysMask & (1 << dayOfWeekMondayZero)) != 0;
        }
    }

    public static final class Decision {
        public final boolean allowed;
        public final int remainingSeconds;
        public final String blockingScope;
        public final String blockingScopeId;

        private Decision(boolean allowed, int remainingSeconds,
                         String blockingScope, String blockingScopeId) {
            this.allowed = allowed;
            this.remainingSeconds = remainingSeconds;
            this.blockingScope = blockingScope;
            this.blockingScopeId = blockingScopeId;
        }
    }

    /** Backwards-compatible daily quota evaluation for callers without a clock. */
    public static Decision evaluate(int usedTotalSeconds, Limit total,
                                    int usedGroupSeconds, Limit group,
                                    int usedAppSeconds, Limit app) {
        return evaluateInternal(usedTotalSeconds, total, usedGroupSeconds, group,
                usedAppSeconds, app, -1, -1);
    }

    /** Evaluates daily quotas and optional weekly time windows. */
    public static Decision evaluate(int usedTotalSeconds, Limit total,
                                    int usedGroupSeconds, Limit group,
                                    int usedAppSeconds, Limit app,
                                    int dayOfWeekMondayZero, int minuteOfDay) {
        return evaluateInternal(usedTotalSeconds, total, usedGroupSeconds, group,
                usedAppSeconds, app, dayOfWeekMondayZero, minuteOfDay);
    }

    private static Decision evaluateInternal(int usedTotalSeconds, Limit total,
                                              int usedGroupSeconds, Limit group,
                                              int usedAppSeconds, Limit app,
                                              int dayOfWeekMondayZero, int minuteOfDay) {
        boolean hasClock = dayOfWeekMondayZero >= 0 && dayOfWeekMondayZero <= 6
                && minuteOfDay >= 0 && minuteOfDay < 1440;
        if (hasClock && total != null && total.isEnabled()
                && total.hasSchedule
                && !total.isScheduledAt(dayOfWeekMondayZero, minuteOfDay)) {
            return new Decision(false, 0, "total", total.scopeId);
        }

        Limit selected = app != null && app.isEnabled() ? app : group;
        if (hasClock && selected != null && selected.hasSchedule
                && !selected.isScheduledAt(dayOfWeekMondayZero, minuteOfDay)) {
            return new Decision(false, 0, selected.scopeType, selected.scopeId);
        }

        int remaining = Integer.MAX_VALUE;
        String scope = null;
        String scopeId = null;

        if (total != null && total.dailyMinutes > 0) {
            int left = remaining(total, usedTotalSeconds);
            remaining = left;
            scope = "total";
            scopeId = total.scopeId;
        }

        int selectedUsed = app != null && app.isEnabled()
                ? usedAppSeconds : usedGroupSeconds;
        if (selected != null && selected.dailyMinutes > 0) {
            int left = remaining(selected, selectedUsed);
            if (left < remaining) {
                remaining = left;
                scope = selected.scopeType;
                scopeId = selected.scopeId;
            }
        }

        if (remaining == Integer.MAX_VALUE) {
            return new Decision(true, Integer.MAX_VALUE, null, null);
        }
        return new Decision(remaining > 0, Math.max(0, remaining), scope, scopeId);
    }

    private static int remaining(Limit limit, int usedSeconds) {
        long allowed = (long) limit.dailyMinutes * 60L;
        long left = allowed - Math.max(0, usedSeconds);
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, left));
    }
}

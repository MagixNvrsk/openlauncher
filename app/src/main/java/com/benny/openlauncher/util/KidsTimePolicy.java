package com.benny.openlauncher.util;

/** Pure policy helpers shared by the KidsHome tracker and its tests. */
public final class KidsTimePolicy {
    private KidsTimePolicy() { }

    public static final class Limit {
        public final int dailyMinutes;
        /** Empty means all day; otherwise "HH:mm-HH:mm". */
        public final String schedule;

        public Limit(int dailyMinutes, String schedule) {
            this.dailyMinutes = Math.max(0, dailyMinutes);
            this.schedule = schedule == null ? "" : schedule.trim();
        }
    }

    public static final class Decision {
        public final boolean blocked;
        public final String scope;

        private Decision(boolean blocked, String scope) {
            this.blocked = blocked;
            this.scope = scope;
        }
    }

    /** Priority is overall day, then group, then individual app. */
    public static Decision evaluate(Limit total, int totalUsedSeconds,
                                    Limit group, int groupUsedSeconds,
                                    Limit app, int appUsedSeconds,
                                    int minuteOfDay) {
        if (total != null && isExhausted(total, totalUsedSeconds, minuteOfDay))
            return new Decision(true, "total");
        if (group != null && isExhausted(group, groupUsedSeconds, minuteOfDay))
            return new Decision(true, "group");
        if (app != null && isExhausted(app, appUsedSeconds, minuteOfDay))
            return new Decision(true, "app");
        return new Decision(false, "");
    }

    public static boolean isAllowedBySchedule(String schedule, int minuteOfDay) {
        if (minuteOfDay < 0 || minuteOfDay >= 1440) return false;
        if (schedule == null || schedule.trim().length() == 0) return true;
        String[] parts = schedule.trim().split("-", -1);
        if (parts.length != 2) return false;
        int start = parseTime(parts[0]);
        int end = parseTime(parts[1]);
        if (start < 0 || end < 0 || start == end) return false;
        if (start < end) return minuteOfDay >= start && minuteOfDay < end;
        return minuteOfDay >= start || minuteOfDay < end;
    }

    private static boolean isExhausted(Limit limit, int usedSeconds, int minuteOfDay) {
        if (!isAllowedBySchedule(limit.schedule, minuteOfDay)) return true;
        return limit.dailyMinutes > 0
                && Math.max(0, usedSeconds) >= limit.dailyMinutes * 60L;
    }

    private static int parseTime(String value) {
        if (value == null || !value.matches("[0-2][0-9]:[0-5][0-9]")) return -1;
        int hour = Integer.parseInt(value.substring(0, 2));
        int minute = Integer.parseInt(value.substring(3, 5));
        if (hour > 23) return -1;
        return hour * 60 + minute;
    }
}

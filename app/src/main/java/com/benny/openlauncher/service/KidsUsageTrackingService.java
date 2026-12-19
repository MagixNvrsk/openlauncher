package com.benny.openlauncher.service;

import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.pm.ServiceInfo;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.app.usage.UsageEvents;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;

import com.benny.openlauncher.R;
import com.benny.openlauncher.activity.KidsHomeActivity;
import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsQuotaScopeResolver;
import com.benny.openlauncher.util.KidsTimeLimitPolicy;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Local foreground usage collector. API 21+ reads UsageStats totals; older
 * Android versions use the legacy top-task API while the service is active.
 * Usage access on API 21+ must be granted by the device owner in system settings.
 */
public final class KidsUsageTrackingService extends Service {
    private static final int NOTIFICATION_ID = 7312;
    private static final String CHANNEL_ID = "kid_usage_tracking";
    private static final String QUOTA_CHANNEL_ID = "kid_quota_alerts";
    private static final int QUOTA_NOTIFICATION_ID = 7313;
    private static final long POLL_INTERVAL_MS = 30000L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean screenOn = true;
    private boolean receiverRegistered;
    private String legacyPackage;
    private long legacyLastTick;
    private long legacyRemainderMs;
    private DatabaseHelper database;
    private String lastBlockedPackage;
    private String lastKnownForegroundPackage;
    private String lastKnownForegroundClass;

    private final Runnable poller = new Runnable() {
        @Override public void run() {
            if (screenOn) {
                if (Build.VERSION.SDK_INT >= 21) {
                    collectUsageStats();
                    monitorForegroundQuota();
                }
                else collectLegacyTask();
            } else if (Build.VERSION.SDK_INT < 21) {
                commitLegacyInterval();
                legacyPackage = null;
            }
            handler.postDelayed(this, Build.VERSION.SDK_INT >= 21
                    ? POLL_INTERVAL_MS : 5000L);
        }
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                screenOn = false;
                if (Build.VERSION.SDK_INT < 21) commitLegacyInterval();
                legacyPackage = null;
            } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                screenOn = true;
                legacyLastTick = System.currentTimeMillis();
            }
        }
    };

    public static boolean hasUsageAccess(Context context) {
        if (Build.VERSION.SDK_INT < 21) return true;
        AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) return false;
        int mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    public static void openUsageAccessSettings(Context context) {
        if (Build.VERSION.SDK_INT >= 21) {
            Intent intent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        database = new DatabaseHelper(this);
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        screenOn = power == null || power.isScreenOn();
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screenReceiver, filter);
        receiverRegistered = true;
        createNotificationChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, buildNotification());
        }
        handler.removeCallbacks(poller);
        legacyLastTick = System.currentTimeMillis();
        handler.post(poller);
        return START_STICKY;
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, KidsHomeActivity.class);
        int pendingFlags = Build.VERSION.SDK_INT >= 23
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pending = PendingIntent.getActivity(this, 0, open, pendingFlags);
        if (Build.VERSION.SDK_INT >= 26) {
            return new Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("KidsHome")
                    .setContentText("Учёт времени использования включён")
                    .setContentIntent(pending)
                    .setOngoing(true)
                    .build();
        }
        return new Notification.Builder(this)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("KidsHome")
                .setContentText("Учёт времени использования включён")
                .setContentIntent(pending)
                .setOngoing(true)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "Учёт времени KidsHome", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Показывает, что учёт времени ребёнка активен.");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
                NotificationChannel quotaChannel = new NotificationChannel(QUOTA_CHANNEL_ID,
                        "Предупреждения о лимите KidsHome", NotificationManager.IMPORTANCE_HIGH);
                quotaChannel.setDescription("Предупреждает ребёнка об окончании разрешённого времени.");
                manager.createNotificationChannel(quotaChannel);
            }
        }
    }

    private void collectUsageStats() {
        if (!hasUsageAccess(this)) return;
        UsageStatsManager manager = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
        if (manager == null) return;
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        long now = System.currentTimeMillis();
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(now));
        List<UsageStats> stats = manager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY, calendar.getTimeInMillis(), now);
        if (stats == null || stats.isEmpty()) return;
        android.content.SharedPreferences prefs =
                getSharedPreferences("kid_usage_snapshots", MODE_PRIVATE);
        android.content.SharedPreferences.Editor editor = prefs.edit();
        for (UsageStats stat : stats) {
            String packageName = stat.getPackageName();
            if (packageName == null || packageName.equals(getPackageName())) continue;
            long totalMs = Math.max(0L, stat.getTotalTimeInForeground());
            String key = day + "|" + packageName;
            long previous = prefs.getLong(key, 0L);
            long delta = Math.max(0L, totalMs - previous);
            long remainder = prefs.getLong(key + "|remainder", 0L);
            long combined = delta + remainder;
            int seconds = (int) Math.min(Integer.MAX_VALUE, combined / 1000L);
            if (seconds > 0) database.addKidUsage(day, packageName, seconds);
            editor.putLong(key, Math.max(previous, totalMs));
            editor.putLong(key + "|remainder", combined % 1000L);
        }
        editor.apply();
    }

    /**
     * Best-effort active-app quota monitor. UsageEvents exposes foreground transitions
     * from API 21; Android 10+ may prevent a background service from opening HOME,
     * so on those releases we show a notification that returns to KidsHome when tapped.
     */
    private void monitorForegroundQuota() {
        if (Build.VERSION.SDK_INT < 21 || !hasUsageAccess(this)) return;
        UsageStatsManager manager = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
        if (manager == null) return;
        long now = System.currentTimeMillis();
        UsageEvents events = manager.queryEvents(Math.max(0L, now - 120000L), now);
        if (events == null) return;
        String foregroundPackage = lastKnownForegroundPackage;
        String foregroundClass = lastKnownForegroundClass;
        UsageEvents.Event event = new UsageEvents.Event();
        while (events.hasNextEvent()) {
            events.getNextEvent(event);
            int type = event.getEventType();
            boolean resumed = Build.VERSION.SDK_INT >= 29
                    ? type == UsageEvents.Event.ACTIVITY_RESUMED
                    : type == UsageEvents.Event.MOVE_TO_FOREGROUND;
            boolean paused = Build.VERSION.SDK_INT >= 29
                    ? type == UsageEvents.Event.ACTIVITY_PAUSED
                    : type == UsageEvents.Event.MOVE_TO_BACKGROUND;
            if (resumed) {
                foregroundPackage = event.getPackageName();
                foregroundClass = event.getClassName();
            } else if (paused && event.getPackageName() != null
                    && event.getPackageName().equals(foregroundPackage)) {
                foregroundPackage = null;
                foregroundClass = null;
            }
        }
        lastKnownForegroundPackage = foregroundPackage;
        lastKnownForegroundClass = foregroundClass;
        if (foregroundPackage == null || foregroundPackage.equals(getPackageName())) {
            lastBlockedPackage = null;
            return;
        }
        List<String> scopes = KidsQuotaScopeResolver.resolveApprovedComponents(
                foregroundPackage, foregroundClass,
                database.getKidAllowedAppComponentsForPackage(foregroundPackage));
        Calendar calendar = Calendar.getInstance();
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(calendar.getTime());
        int dayOfWeek = (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7;
        int minuteOfDay = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE);
        int usedTotal = database.getKidTotalUsageSeconds(day);
        KidsTimeLimitPolicy.Decision blocking = null;
        if (scopes.isEmpty()) {
            blocking = evaluateMonitorScope(day, dayOfWeek, minuteOfDay,
                    foregroundPackage, null, usedTotal);
        } else {
            for (String component : scopes) {
                KidsTimeLimitPolicy.Decision decision = evaluateMonitorScope(
                        day, dayOfWeek, minuteOfDay, foregroundPackage, component, usedTotal);
                if (!decision.allowed) {
                    blocking = decision;
                    break;
                }
            }
        }
        if (blocking == null) {
            lastBlockedPackage = null;
            return;
        }
        if (foregroundPackage.equals(lastBlockedPackage)) return;
        lastBlockedPackage = foregroundPackage;
        showQuotaAlert();
    }

    private KidsTimeLimitPolicy.Decision evaluateMonitorScope(
            String day, int dayOfWeek, int minuteOfDay, String foregroundPackage,
            String approvedComponent, int usedTotal) {
        long groupId = approvedComponent == null ? -1L
                : database.getKidGroupIdForComponent(approvedComponent);
        DatabaseHelper.KidTimeLimit totalRow = database.getKidTimeLimit("total", "all");
        DatabaseHelper.KidTimeLimit groupRow = groupId < 0 ? null : database.getKidTimeLimit("group", String.valueOf(groupId));
        DatabaseHelper.KidTimeLimit appRow = approvedComponent == null ? null
                : database.getKidTimeLimit("app", approvedComponent);
        KidsTimeLimitPolicy.Limit total = toPolicyLimit(totalRow,
                database.getKidApprovedExtraMinutes(day, "total", "all"));
        KidsTimeLimitPolicy.Limit group = toPolicyLimit(groupRow,
                groupId < 0 ? 0 : database.getKidApprovedExtraMinutes(day, "group", String.valueOf(groupId)));
        KidsTimeLimitPolicy.Limit app = toPolicyLimit(appRow,
                approvedComponent == null ? 0 : database.getKidApprovedExtraMinutes(day, "app", approvedComponent));
        int usedGroup = groupId < 0 ? 0 : database.getKidGroupUsageSeconds(day, groupId);
        int usedApp = database.getKidUsageSeconds(day, foregroundPackage);
        return KidsTimeLimitPolicy.evaluate(usedTotal, total, usedGroup, group, usedApp, app, dayOfWeek, minuteOfDay);
    }

    private KidsTimeLimitPolicy.Limit toPolicyLimit(DatabaseHelper.KidTimeLimit row,
                                                     int extraMinutes) {
        if (row == null) return null;
        int approvedExtra = Math.max(0, extraMinutes);
        String encoded = row.scheduleJson;
        if (encoded != null && encoded.startsWith("v1|")) {
            String[] parts = encoded.split("\\|");
            if (parts.length == 4) {
                try {
                    int mask = Integer.parseInt(parts[1]);
                    int start = Integer.parseInt(parts[2]);
                    int end = Integer.parseInt(parts[3]);
                    if (mask > 0 && mask <= 0x7f && start >= 0 && start < 1440 && end >= 0 && end < 1440)
                        return new KidsTimeLimitPolicy.Limit(row.scopeType, row.scopeId,
                                row.dailyMinutes + approvedExtra, start, end, mask);
                } catch (NumberFormatException ignored) { }
            }
        }
        int effectiveMinutes = row.dailyMinutes + approvedExtra;
        if (effectiveMinutes <= 0) return null;
        return new KidsTimeLimitPolicy.Limit(row.scopeType, row.scopeId, effectiveMinutes);
    }

    private void showQuotaAlert() {
        if (Build.VERSION.SDK_INT <= 28) {
            try {
                Intent home = new Intent(Intent.ACTION_MAIN);
                home.addCategory(Intent.CATEGORY_HOME);
                home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(home);
                return;
            } catch (RuntimeException ignored) { }
        }
        Intent open = new Intent(this, KidsHomeActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pending = PendingIntent.getActivity(this, QUOTA_NOTIFICATION_ID, open, flags);
        Notification notification;
        if (Build.VERSION.SDK_INT >= 26) {
            notification = new Notification.Builder(this, QUOTA_CHANNEL_ID).setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Время для отдыха").setContentText("Разрешённое время закончилось. Нажмите, чтобы вернуться домой.").setContentIntent(pending).setAutoCancel(true).build();
        } else {
            notification = new Notification.Builder(this).setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Время для отдыха").setContentText("Разрешённое время закончилось. Нажмите, чтобы вернуться домой.").setContentIntent(pending).setAutoCancel(true).build();
        }
        NotificationManager notifications = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (notifications != null) notifications.notify(QUOTA_NOTIFICATION_ID, notification);
    }
    private void collectLegacyTask() {
        ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (manager == null) return;
        String topPackage = null;
        try {
            List<ActivityManager.RunningTaskInfo> tasks = manager.getRunningTasks(1);
            if (tasks != null && !tasks.isEmpty() && tasks.get(0).topActivity != null) {
                topPackage = tasks.get(0).topActivity.getPackageName();
            }
        } catch (SecurityException ignored) { }
        long now = System.currentTimeMillis();
        if (topPackage == null || topPackage.equals(getPackageName())) {
            commitLegacyInterval();
            legacyPackage = null;
        } else if (!topPackage.equals(legacyPackage)) {
            commitLegacyInterval();
            legacyPackage = topPackage;
            legacyLastTick = now;
        } else {
            long elapsed = Math.max(0L, now - legacyLastTick) + legacyRemainderMs;
            int seconds = (int) Math.min(Integer.MAX_VALUE, elapsed / 1000L);
            if (seconds > 0) {
                database.addKidUsage(today(), legacyPackage, seconds);
                legacyRemainderMs = elapsed % 1000L;
            }
            legacyLastTick = now;
        }
    }

    private void commitLegacyInterval() {
        if (legacyPackage == null || legacyLastTick == 0L) return;
        long elapsed = Math.max(0L, System.currentTimeMillis() - legacyLastTick)
                + legacyRemainderMs;
        int seconds = (int) Math.min(Integer.MAX_VALUE, elapsed / 1000L);
        if (seconds > 0) database.addKidUsage(today(), legacyPackage, seconds);
        legacyRemainderMs = elapsed % 1000L;
        legacyLastTick = System.currentTimeMillis();
    }

    private String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new Date(System.currentTimeMillis()));
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(poller);
        if (Build.VERSION.SDK_INT < 21) commitLegacyInterval();
        if (receiverRegistered) unregisterReceiver(screenReceiver);
        if (database != null) database.close();
        stopForeground(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}

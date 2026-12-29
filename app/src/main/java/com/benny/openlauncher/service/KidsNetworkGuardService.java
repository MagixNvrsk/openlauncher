package com.benny.openlauncher.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

import com.benny.openlauncher.R;
import com.benny.openlauncher.activity.KidsHomeActivity;
import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsDeviceOwnerManager;
import com.benny.openlauncher.util.KidsNetworkPolicy;
import com.benny.openlauncher.util.KidsRemotePolicy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Local VPN filter prototype (remote scope, stage 1).
 *
 * <p>Routes every launchable user application that is not allowed to use the internet
 * into an empty local tunnel where packets are dropped: the service never reads,
 * forwards, decrypts, proxies or logs traffic. System exceptions
 * ({@link KidsNetworkPolicy#systemExceptions()}), KidsHome itself and KidsHome Remote
 * bypass the tunnel (split tunnelling). Online functions are disabled by default, so
 * the prototype blocks all launchable user applications.</p>
 *
 * <p>Variant A: the service is started explicitly by the parent (or through always-on
 * VPN). When the service is not running, blocked applications can use the network again
 * until it restarts — Device Owner restrictions and auto-restart narrow that window.</p>
 */
public final class KidsNetworkGuardService extends VpnService {
    public static final String CHANNEL_ID = "kid_network_guard";
    /** Explicit stop command: closes the tunnel and stops the service. */
    public static final String ACTION_STOP = "com.benny.openlauncher.action.STOP_NETWORK_GUARD";
    private static final int NOTIFICATION_ID = 7314;
    private static final String SESSION_NAME = "KidsHome network guard";
    private static final String ADDRESS_V4 = "10.111.222.1";
    private static final int PREFIX_V4 = 32;
    private static final String ADDRESS_V6 = "fd00:111:222::1";
    private static final int PREFIX_V6 = 128;
    private static final int MTU = 1500;

    private static volatile boolean running;
    private ParcelFileDescriptor tunnel;
    private boolean foregroundStarted;

    /** True while the blocking tunnel is established. */
    public static boolean isRunning() {
        return running;
    }

    /** Starts the guard after the parent granted the system VPN consent. */
    public static void start(Context context) {
        context.startForegroundService(new Intent(context, KidsNetworkGuardService.class));
    }

    /**
     * Stops the guard and closes the blocking tunnel. The system keeps the VpnService
     * bound while the tunnel is up, so plain stopService() does not destroy it: the
     * explicit ACTION_STOP intent makes the service close the tunnel itself.
     */
    public static void stop(Context context) {
        Intent intent = new Intent(context, KidsNetworkGuardService.class);
        intent.setAction(ACTION_STOP);
        try {
            context.startService(intent);
        } catch (RuntimeException error) {
            context.stopService(new Intent(context, KidsNetworkGuardService.class));
        }
    }

    /** Rebuilds the tunnel with the current policy while the guard is running. */
    public static void refreshIfRunning(Context context) {
        if (!running) return;
        try {
            context.startService(new Intent(context, KidsNetworkGuardService.class));
        } catch (RuntimeException ignored) { }
    }

    @Override public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            closeTunnel();
            if (foregroundStarted) {
                stopForeground(true);
                foregroundStarted = false;
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundSafe();
        if (KidsDeviceOwnerManager.isPaused(this)) {
            // Device Owner pause: always-on VPN may restart this service, but the filter
            // must stay off until the parent resumes the protected mode.
            closeTunnel();
            stopForeground(true);
            foregroundStarted = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        establishTunnel();
        if (!running) stopSelf();
        return START_STICKY;
    }

    @Override public void onRevoke() {
        closeTunnel();
        stopSelf();
    }

    @Override public void onDestroy() {
        closeTunnel();
        if (foregroundStarted) {
            stopForeground(true);
            foregroundStarted = false;
        }
        super.onDestroy();
    }

    private void startForegroundSafe() {
        Intent open = new Intent(this, KidsHomeActivity.class);
        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pending = PendingIntent.getActivity(this, 0, open, pendingFlags);
        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("KidsHome")
                .setContentText("Сетевой фильтр активен")
                .setContentIntent(pending)
                .setOngoing(true)
                .build();
        startForeground(NOTIFICATION_ID, notification);
        foregroundStarted = true;
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                "Сетевой фильтр KidsHome", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Показывает, что локальный сетевой фильтр активен.");
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.createNotificationChannel(channel);
    }

    private void establishTunnel() {
        closeTunnel();
        List<String> blocked = computeBlockedPackages();
        if (blocked.isEmpty()) {
            running = false;
            return;
        }
        VpnService.Builder builder = new Builder();
        builder.setSession(SESSION_NAME);
        builder.setMtu(MTU);
        builder.addAddress(ADDRESS_V4, PREFIX_V4);
        builder.addRoute("0.0.0.0", 0);
        try {
            builder.addAddress(ADDRESS_V6, PREFIX_V6);
            builder.addRoute("::", 0);
        } catch (RuntimeException ignored) {
            // IPv6 may be unavailable on some devices/OEMs; IPv4 blocking still works.
        }
        int added = 0;
        try {
            for (String packageName : blocked) {
                try {
                    builder.addAllowedApplication(packageName);
                    added++;
                } catch (PackageManager.NameNotFoundException ignored) { }
            }
            if (added == 0) {
                running = false;
                return;
            }
            tunnel = builder.establish();
            running = tunnel != null;
        } catch (RuntimeException error) {
            running = false;
            tunnel = null;
        }
    }

    private List<String> computeBlockedPackages() {
        Set<String> launchableUserPackages = new HashSet<>();
        try {
            PackageManager pm = getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> activities = pm.queryIntentActivities(main, 0);
            if (activities != null) {
                for (ResolveInfo resolveInfo : activities) {
                    if (resolveInfo == null || resolveInfo.activityInfo == null
                            || resolveInfo.activityInfo.applicationInfo == null) continue;
                    ApplicationInfo app = resolveInfo.activityInfo.applicationInfo;
                    if ((app.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                    if (app.packageName != null) launchableUserPackages.add(app.packageName);
                }
            }
        } catch (RuntimeException ignored) { }
        List<String> allowedOnline = Collections.emptyList();
        DatabaseHelper database = null;
        try {
            database = new DatabaseHelper(this);
            allowedOnline = KidsRemotePolicy.onlineAllowedPackages(
                    database.isKidOnlineAccessEnabled(), database.getKidOnlineAllowedPackages());
        } catch (RuntimeException ignored) {
        } finally {
            if (database != null) {
                try { database.close(); } catch (RuntimeException ignored) { }
            }
        }
        return KidsNetworkPolicy.selectBlockedPackages(launchableUserPackages,
                allowedOnline, getPackageName());
    }

    private void closeTunnel() {
        running = false;
        if (tunnel != null) {
            try {
                tunnel.close();
            } catch (IOException ignored) { }
            tunnel = null;
        }
    }
}

package com.benny.openlauncher.util;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.telephony.SmsManager;

import com.benny.openlauncher.receivers.KidsMmsDownloadResultReceiver;

import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Starts an MMS download through the platform {@link SmsManager#downloadMultimediaMessage}
 * API (API 21+). The downloaded PDU is written by the system telephony process into a private
 * file exposed through our own FileProvider, using a temporary URI grant. No app-level network
 * permission is requested: downloading relies solely on the platform MMS stack.
 */
public final class KidsMmsDownloader {
    public static final int KIND_PASS_THROUGH = 0;
    public static final int KIND_ALLOW = 1;
    public static final int KIND_QUARANTINE = 2;

    public static final String EXTRA_KIND = "com.benny.openlauncher.extra.MMS_KIND";
    public static final String EXTRA_REQUEST_ID = "com.benny.openlauncher.extra.MMS_REQUEST_ID";
    public static final String EXTRA_QUARANTINE_ID = "com.benny.openlauncher.extra.MMS_QUARANTINE_ID";
    public static final String EXTRA_SENDER = "com.benny.openlauncher.extra.MMS_SENDER";
    public static final String EXTRA_TIMESTAMP = "com.benny.openlauncher.extra.MMS_TIMESTAMP";

    private static final AtomicInteger NEXT_REQUEST_ID = new AtomicInteger(
            ((int) (System.currentTimeMillis() & 0x1fffffff)) | 1);

    /**
     * Packages that may host the platform MMS download service on AOSP and common OEM builds.
     * A missing package is ignored by the platform; grants are revoked when the result arrives.
     */
    private static final String[] MMS_SERVICE_PACKAGES = {
            "com.android.phone",
            "com.android.mms.service",
            "com.android.mms",
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging"
    };

    private KidsMmsDownloader() { }

    public static int nextRequestId() {
        int id = NEXT_REQUEST_ID.incrementAndGet();
        if (id <= 0) {
            NEXT_REQUEST_ID.set(2);
            id = 2;
        }
        return id;
    }

    public static boolean start(Context context, int kind, int requestId, long quarantineId,
                                String sender, long timestampMs, String contentLocation,
                                int subscriptionId) {
        if (context == null || Build.VERSION.SDK_INT < 21) return false;
        if (kind != KIND_PASS_THROUGH && kind != KIND_ALLOW && kind != KIND_QUARANTINE) {
            return false;
        }
        if (contentLocation == null) return false;
        String location = contentLocation.trim();
        if (location.length() == 0 || location.length() > 4096) return false;
        if (kind == KIND_QUARANTINE && quarantineId <= 0L) return false;
        if (kind != KIND_QUARANTINE && requestId <= 0) return false;

        File file = kind == KIND_QUARANTINE
                ? KidsMmsFileStore.quarantineFile(context, quarantineId)
                : KidsMmsFileStore.pendingFile(context, requestId);
        if (!KidsMmsFileStore.prepareDownloadFile(file)) return false;
        KidsMmsFileStore.cleanupOld(context);

        Uri uri;
        try {
            uri = KidsMmsFileStore.uriFor(context, file);
        } catch (RuntimeException ignored) {
            KidsMmsFileStore.deleteQuietly(file);
            return false;
        }
        if (uri == null) {
            KidsMmsFileStore.deleteQuietly(file);
            return false;
        }
        grantPhoneAccess(context, uri);
        try {
            Intent result = new Intent(context, KidsMmsDownloadResultReceiver.class);
            result.setAction(KidsMmsDownloadResultReceiver.ACTION_MMS_DOWNLOAD_RESULT);
            result.putExtra(EXTRA_KIND, kind);
            result.putExtra(EXTRA_REQUEST_ID, requestId);
            result.putExtra(EXTRA_QUARANTINE_ID, quarantineId);
            result.putExtra(EXTRA_SENDER, sender == null ? "" : sender);
            result.putExtra(EXTRA_TIMESTAMP, timestampMs);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                // SmsManager needs to attach extras (HTTP status) to the result intent.
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            // On API 23-30 no immutability flag is set: FLAG_IMMUTABLE would drop the
            // fill-in extras carrying the HTTP status. The intent is explicit.
            int pendingRequestCode = requestId > 0 ? requestId : nextRequestId();
            PendingIntent pending = PendingIntent.getBroadcast(
                    context, pendingRequestCode, result, flags);
            SmsManager manager = smsManager(subscriptionId);
            if (manager == null) throw new IllegalStateException("SmsManager unavailable");
            manager.downloadMultimediaMessage(context.getApplicationContext(), location, uri,
                    new Bundle(), pending);
            return true;
        } catch (RuntimeException error) {
            revokePhoneAccess(context, uri);
            KidsMmsFileStore.deleteQuietly(file);
            if (kind == KIND_QUARANTINE && context != null) {
                updateQuarantineState(context, quarantineId,
                        DatabaseHelper.QUARANTINE_STATE_FAILED,
                        "Не удалось запустить загрузку MMS.", "", "");
            }
            return false;
        }
    }

    public static void grantPhoneAccess(Context context, Uri uri) {
        if (context == null || uri == null) return;
        int modeFlags = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_READ_URI_PERMISSION;
        for (String packageName : MMS_SERVICE_PACKAGES) {
            try {
                context.grantUriPermission(packageName, uri, modeFlags);
            } catch (RuntimeException ignored) { }
        }
    }

    public static void revokePhoneAccess(Context context, Uri uri) {
        if (context == null || uri == null) return;
        int modeFlags = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if (Build.VERSION.SDK_INT >= 26) {
            for (String packageName : MMS_SERVICE_PACKAGES) {
                try {
                    context.revokeUriPermission(packageName, uri, modeFlags);
                } catch (RuntimeException ignored) { }
            }
            return;
        }
        // Before API 26 only the package-less overload exists; it revokes all temporary
        // grants for this private URI, which is exactly the grant handed to the MMS stack.
        try {
            context.revokeUriPermission(uri, modeFlags);
        } catch (RuntimeException ignored) { }
    }

    private static SmsManager smsManager(int subscriptionId) {
        if (Build.VERSION.SDK_INT >= 22 && subscriptionId > 0) {
            try {
                SmsManager bySubscription =
                        SmsManager.getSmsManagerForSubscriptionId(subscriptionId);
                if (bySubscription != null) return bySubscription;
            } catch (RuntimeException ignored) { }
        }
        try {
            return SmsManager.getDefault();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static void updateQuarantineState(Context context, long quarantineId,
                                              String state, String error,
                                              String localPath, String summary) {
        DatabaseHelper database = null;
        try {
            database = new DatabaseHelper(context);
            database.updateKidQuarantineDownload(quarantineId, state, error, localPath, summary);
        } catch (RuntimeException ignored) {
        } finally {
            if (database != null) database.close();
        }
    }
}

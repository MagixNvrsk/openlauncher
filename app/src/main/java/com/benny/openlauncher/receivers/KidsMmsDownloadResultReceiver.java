package com.benny.openlauncher.receivers;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.telephony.SmsManager;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsCommunicationPolicy;
import com.benny.openlauncher.util.KidsDefaultSmsRole;
import com.benny.openlauncher.util.KidsMmsDownloader;
import com.benny.openlauncher.util.KidsMmsFileStore;
import com.benny.openlauncher.util.KidsMmsPdu;
import com.benny.openlauncher.util.KidsSmsNotifications;
import com.benny.openlauncher.util.KidsTelephonyStore;

import java.io.File;

/**
 * Receives the result of a platform MMS download started by {@link KidsMmsDownloader}.
 * Not exported; invoked only through our explicit PendingIntent. If the default SMS/MMS role
 * was lost while the download was in flight, no provider writes or notifications are performed
 * and the temporary file is removed.
 */
public final class KidsMmsDownloadResultReceiver extends BroadcastReceiver {
    public static final String ACTION_MMS_DOWNLOAD_RESULT =
            "com.benny.openlauncher.action.MMS_DOWNLOAD_RESULT";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!ACTION_MMS_DOWNLOAD_RESULT.equals(intent.getAction())) return;

        int kind = intent.getIntExtra(KidsMmsDownloader.EXTRA_KIND, -1);
        int requestId = intent.getIntExtra(KidsMmsDownloader.EXTRA_REQUEST_ID, 0);
        long quarantineId = intent.getLongExtra(KidsMmsDownloader.EXTRA_QUARANTINE_ID, 0L);
        String extraSender = intent.getStringExtra(KidsMmsDownloader.EXTRA_SENDER);
        long extraTimestamp = intent.getLongExtra(KidsMmsDownloader.EXTRA_TIMESTAMP, 0L);
        if (kind != KidsMmsDownloader.KIND_ALLOW
                && kind != KidsMmsDownloader.KIND_PASS_THROUGH
                && kind != KidsMmsDownloader.KIND_QUARANTINE) {
            return;
        }
        if (kind == KidsMmsDownloader.KIND_QUARANTINE && quarantineId <= 0L) return;
        if (kind != KidsMmsDownloader.KIND_QUARANTINE && requestId <= 0) return;

        File file = kind == KidsMmsDownloader.KIND_QUARANTINE
                ? KidsMmsFileStore.quarantineFile(context, quarantineId)
                : KidsMmsFileStore.pendingFile(context, requestId);

        if (!KidsDefaultSmsRole.isHeld(context)) {
            // Role lost mid-download: stop provider writes and default-delivery handling before
            // touching the result or granting any FileProvider URI.
            KidsMmsFileStore.deleteQuietly(file);
            if (kind == KidsMmsDownloader.KIND_QUARANTINE) {
                DatabaseHelper database = null;
                try {
                    database = new DatabaseHelper(context);
                    database.updateKidQuarantineDownload(quarantineId,
                            DatabaseHelper.QUARANTINE_STATE_FAILED,
                            "Роль приложения SMS/MMS по умолчанию потеряна — загрузка "
                                    + "остановлена.",
                            "", "");
                } catch (RuntimeException ignored) {
                } finally {
                    if (database != null) database.close();
                }
            }
            return;
        }

        Uri uri = null;
        try {
            uri = KidsMmsFileStore.uriFor(context, file);
        } catch (RuntimeException ignored) { }

        DatabaseHelper database = null;
        try {
            int resultCode = getResultCode();
            int httpStatus = 0;
            if (Build.VERSION.SDK_INT >= 22) {
                try {
                    int status = intent.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0);
                    if (status > 0) httpStatus = status;
                } catch (RuntimeException ignored) { }
            }

            KidsMmsPdu.Message message = null;
            if (resultCode == Activity.RESULT_OK) {
                byte[] pdu = KidsMmsFileStore.readBytes(file,
                        KidsMmsFileStore.MAX_PDU_BYTES);
                if (pdu != null) message = KidsMmsPdu.parseRetrieve(pdu);
            }

            database = new DatabaseHelper(context);
            if (message != null && message.valid) {
                handleSuccess(context, database, kind, quarantineId, file, message,
                        extraSender, extraTimestamp);
            } else {
                handleFailure(context, database, kind, quarantineId, file, resultCode,
                        httpStatus, extraSender, extraTimestamp,
                        resultCode == Activity.RESULT_OK);
            }
        } catch (RuntimeException ignored) {
            // Download result handling must never crash the receiver.
            KidsMmsFileStore.deleteQuietly(file);
        } finally {
            if (database != null) database.close();
            if (uri != null) KidsMmsDownloader.revokePhoneAccess(context, uri);
        }
    }

    private static void handleSuccess(Context context, DatabaseHelper database, int kind,
                                      long quarantineId, File file, KidsMmsPdu.Message message,
                                      String extraSender, long extraTimestamp) {
        String sender = message.sender == null ? "" : message.sender.trim();
        if (!KidsCommunicationPolicy.isValidNumber(sender)) {
            sender = extraSender == null ? "" : extraSender.trim();
        }
        long timestamp = extraTimestamp > 0L ? extraTimestamp
                : (message.dateMs > 0L ? message.dateMs : System.currentTimeMillis());

        if (kind == KidsMmsDownloader.KIND_QUARANTINE) {
            // Parent-requested download of a quarantined MMS: keep the PDU in private storage
            // and record a safe text summary; never write it to the provider or show it to the
            // child.
            String summary = message.previewText();
            if (message.hasDownloadableAttachment()) {
                String note = "Есть вложение.";
                summary = summary.length() == 0 ? note : summary + "\n" + note;
            }
            boolean updated = database.updateKidQuarantineDownload(quarantineId,
                    DatabaseHelper.QUARANTINE_STATE_DOWNLOADED, "", file.getAbsolutePath(),
                    summary);
            if (!updated) {
                // The parent deleted the quarantine entry while the download was in flight.
                KidsMmsFileStore.deleteQuietly(file);
            }
            return;
        }

        if (!file.exists() || !file.isFile()) {
            handleFailure(context, database, kind, quarantineId, file, Activity.RESULT_OK,
                    0, extraSender, extraTimestamp, true);
            return;
        }

        Uri inserted = KidsTelephonyStore.insertMmsInbox(context, message, timestamp);
        if (kind == KidsMmsDownloader.KIND_ALLOW) {
            String preview = message.previewText();
            if (KidsCommunicationPolicy.isValidNumber(sender) && preview.length() > 0) {
                database.saveKidSmsMessage(
                        KidsCommunicationPolicy.conversationKey(sender), "in", preview, timestamp);
            }
            database.logKidPhoneEvent(inserted == null ? "mms_provider_failed" : "mms_incoming",
                    sender, timestamp, "in");
            KidsSmsNotifications.notifyAllowedMms(context, sender, timestamp);
        } else if (inserted == null) {
            database.logKidPhoneEvent("mms_pass_through_failed", sender, timestamp, "in");
            KidsSmsNotifications.notifyPassThroughStoreFailed(context);
        } else {
            database.logKidPhoneEvent("mms_pass_through", sender, timestamp, "in");
            KidsSmsNotifications.notifyPassThrough(context, true);
        }
        KidsMmsFileStore.deleteQuietly(file);
    }

    private static void handleFailure(Context context, DatabaseHelper database, int kind,
                                      long quarantineId, File file, int resultCode,
                                      int httpStatus, String extraSender, long extraTimestamp,
                                      boolean parseFailure) {
        String sender = extraSender == null ? "" : extraSender.trim();
        long timestamp = extraTimestamp > 0L ? extraTimestamp : System.currentTimeMillis();
        if (kind == KidsMmsDownloader.KIND_QUARANTINE) {
            database.updateKidQuarantineDownload(quarantineId,
                    DatabaseHelper.QUARANTINE_STATE_FAILED,
                    failureMessage(resultCode, httpStatus, parseFailure), "", "");
            KidsMmsFileStore.deleteQuietly(file);
            return;
        }
        KidsMmsFileStore.deleteQuietly(file);
        if (kind == KidsMmsDownloader.KIND_ALLOW) {
            database.logKidPhoneEvent("mms_download_failed", sender, timestamp, "in");
            KidsSmsNotifications.notifyMmsDownloadFailed(context);
        } else {
            database.logKidPhoneEvent("mms_pass_through_failed", sender, timestamp, "in");
            KidsSmsNotifications.notifyPassThroughStoreFailed(context);
        }
    }

    private static String failureMessage(int resultCode, int httpStatus, boolean parseFailure) {
        if (parseFailure) return "Не удалось разобрать полученное MMS.";
        if (httpStatus > 0) {
            return "Сервер MMS вернул ошибку HTTP " + httpStatus + ".";
        }
        if (resultCode == SmsManager.MMS_ERROR_INVALID_APN) {
            return "Не настроена точка доступа MMS (APN).";
        }
        if (resultCode == SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS) {
            return "Не удалось подключиться к серверу MMS.";
        }
        if (resultCode == SmsManager.MMS_ERROR_IO_ERROR) {
            return "Ошибка ввода-вывода при загрузке MMS.";
        }
        if (resultCode == SmsManager.MMS_ERROR_CONFIGURATION_ERROR) {
            return "Ошибка настроек MMS.";
        }
        if (resultCode == SmsManager.MMS_ERROR_HTTP_FAILURE) {
            return "Сервер MMS недоступен.";
        }
        if (resultCode == SmsManager.MMS_ERROR_UNSPECIFIED) {
            return "Не удалось скачать MMS (неизвестная ошибка).";
        }
        return "Не удалось скачать MMS (код " + resultCode + ").";
    }
}

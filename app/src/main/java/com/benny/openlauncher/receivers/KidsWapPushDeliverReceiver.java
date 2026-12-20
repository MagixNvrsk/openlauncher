package com.benny.openlauncher.receivers;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsCommsUtils;
import com.benny.openlauncher.util.KidsCommunicationPolicy;
import com.benny.openlauncher.util.KidsDefaultSmsRole;
import com.benny.openlauncher.util.KidsMmsDownloader;
import com.benny.openlauncher.util.KidsMmsFileStore;
import com.benny.openlauncher.util.KidsMmsPdu;
import com.benny.openlauncher.util.KidsMmsQuarantinePolicy;
import com.benny.openlauncher.util.KidsSmsDeliveryPolicy;
import com.benny.openlauncher.util.KidsSmsNotifications;

import java.util.List;

/**
 * Handles {@code WAP_PUSH_DELIVER} (MMS notification) while KidsHome holds the default SMS/MMS
 * role (API 21+).
 *
 * <p>Only the small MMS notification PDU is parsed. Allowed notifications are downloaded through
 * the platform {@code SmsManager} stack and stored in the Telephony provider; blocked ones are
 * kept in the parent-only quarantine as metadata and are downloaded only when a parent explicitly
 * requests it; while SMS/inbound SMS is disabled under the held role every MMS is passed through
 * to the provider.</p>
 */
public final class KidsWapPushDeliverReceiver extends BroadcastReceiver {
    private static final String ACTION_WAP_PUSH_DELIVER =
            "android.provider.Telephony.WAP_PUSH_DELIVER";
    private static final String MMS_MIME_TYPE = "application/vnd.wap.mms-message";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!ACTION_WAP_PUSH_DELIVER.equals(intent.getAction())) return;
        if (!KidsDefaultSmsRole.isHeld(context)) return;
        String mime = intent.getType();
        if (mime == null || !MMS_MIME_TYPE.equalsIgnoreCase(mime.trim())) return;

        byte[] pdu = extractPdu(intent);
        if (pdu == null || pdu.length == 0 || pdu.length > KidsMmsFileStore.MAX_PDU_BYTES) {
            return;
        }
        KidsMmsPdu.Notification notification;
        try {
            notification = KidsMmsPdu.parseNotification(pdu);
        } catch (RuntimeException ignored) {
            return;
        }
        if (notification == null || !notification.valid) return;

        DatabaseHelper database = null;
        try {
            String sender = notification.sender == null ? "" : notification.sender.trim();
            String contentLocation = notification.contentLocation == null
                    ? "" : notification.contentLocation.trim();
            long timestamp = notification.dateMs > 0L
                    ? notification.dateMs : System.currentTimeMillis();
            int subscriptionId = extractSubscriptionId(intent);

            database = new DatabaseHelper(context);
            boolean smsEnabled = database.isKidCommEnabled(
                    DatabaseHelper.COMM_SMS_ENABLED, false);
            boolean inboundEnabled = database.isKidCommEnabled(
                    DatabaseHelper.COMM_SMS_INBOUND_ENABLED, false);
            List<String> allowed = KidsCommsUtils.numbers(database.getKidAllowedContacts());
            List<String> blocked = KidsCommsUtils.numbers(database.getKidBlockedContacts());
            boolean senderAllowed = KidsCommunicationPolicy.isValidNumber(sender)
                    && KidsCommunicationPolicy.isAllowed(sender, database.getKidContactMode(),
                    allowed, blocked);

            int decision = KidsSmsDeliveryPolicy.decide(true, smsEnabled, inboundEnabled,
                    senderAllowed);
            if (decision == KidsSmsDeliveryPolicy.DECISION_IGNORE) return;
            if (contentLocation.length() > 0 && isDuplicatePush(context, contentLocation)) return;

            if (decision == KidsSmsDeliveryPolicy.DECISION_QUARANTINE) {
                // Metadata only: the attachment is never downloaded automatically.
                database.insertKidMmsQuarantine(sender, notification.subject, timestamp,
                        KidsSmsDeliveryPolicy.REASON_BLOCKED_SENDER, contentLocation,
                        notification.transactionId, notification.sizeBytes,
                        notification.expiryMs, subscriptionId);
                database.logKidPhoneEvent("mms_blocked_incoming", sender, timestamp, "in");
                return;
            }

            if (contentLocation.length() == 0) {
                if (decision == KidsSmsDeliveryPolicy.DECISION_ALLOW) {
                    database.logKidPhoneEvent("mms_download_failed", sender, timestamp, "in");
                    KidsSmsNotifications.notifyMmsDownloadFailed(context);
                } else {
                    database.logKidPhoneEvent("mms_pass_through_failed", sender, timestamp, "in");
                    KidsSmsNotifications.notifyPassThroughStoreFailed(context);
                }
                return;
            }

            int kind = decision == KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH
                    ? KidsMmsDownloader.KIND_PASS_THROUGH : KidsMmsDownloader.KIND_ALLOW;
            int requestId = KidsMmsDownloader.nextRequestId();
            boolean started = KidsMmsDownloader.start(context, kind, requestId, 0L, sender,
                    timestamp, contentLocation, subscriptionId);
            if (!started) {
                if (decision == KidsSmsDeliveryPolicy.DECISION_ALLOW) {
                    database.logKidPhoneEvent("mms_download_failed", sender, timestamp, "in");
                    KidsSmsNotifications.notifyMmsDownloadFailed(context);
                } else {
                    database.logKidPhoneEvent("mms_pass_through_failed", sender, timestamp, "in");
                    KidsSmsNotifications.notifyPassThroughStoreFailed(context);
                }
            }
        } catch (RuntimeException ignored) {
            // Incoming MMS notifications must never crash the receiver.
        } finally {
            if (database != null) database.close();
        }
    }

    private static boolean isDuplicatePush(Context context, String contentLocation) {
        if (context == null || contentLocation == null || contentLocation.length() == 0) {
            return false;
        }
        try {
            android.content.SharedPreferences prefs = context.getSharedPreferences(
                    "kid_mms_push_state", Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            String lastLocation = prefs.getString("last_location", "");
            long lastAt = prefs.getLong("last_at", 0L);
            if (contentLocation.equals(lastLocation)
                    && KidsMmsQuarantinePolicy.isDuplicatePush(lastAt, now,
                    KidsMmsQuarantinePolicy.PUSH_DEDUP_WINDOW_MS)) {
                return true;
            }
            prefs.edit().putString("last_location", contentLocation)
                    .putLong("last_at", now).apply();
            return false;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static byte[] extractPdu(Intent intent) {
        try {
            byte[] data = intent.getByteArrayExtra("data");
            if (data != null) return data;
        } catch (RuntimeException ignored) { }
        try {
            Object extra = intent.getExtras() == null ? null : intent.getExtras().get("pdus");
            if (extra instanceof byte[]) return (byte[]) extra;
            if (extra instanceof Object[]) {
                for (Object item : (Object[]) extra) {
                    if (item instanceof byte[]) return (byte[]) item;
                }
            }
        } catch (RuntimeException ignored) { }
        return null;
    }

    private static int extractSubscriptionId(Intent intent) {
        try {
            int subscription = intent.getIntExtra("subscription", -1);
            if (subscription > 0) return subscription;
            subscription = intent.getIntExtra("subscription_id", -1);
            if (subscription > 0) return subscription;
        } catch (RuntimeException ignored) { }
        return -1;
    }
}

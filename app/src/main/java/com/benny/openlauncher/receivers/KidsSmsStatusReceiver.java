package com.benny.openlauncher.receivers;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsCommunicationPolicy;
import com.benny.openlauncher.util.KidsSmsNotifications;

/**
 * Receives the platform result of outgoing {@code SmsManager.sendTextMessage} calls started by
 * {@link com.benny.openlauncher.util.KidsSmsSender}. Not exported; reached only through our
 * explicit PendingIntent. Failures are logged locally (without message bodies) and shown as a
 * generic, privacy-safe notification.
 */
public final class KidsSmsStatusReceiver extends BroadcastReceiver {
    public static final String ACTION_SMS_SENT_STATUS =
            "com.benny.openlauncher.action.SMS_SENT_STATUS";
    public static final String EXTRA_ADDRESS =
            "com.benny.openlauncher.extra.SMS_STATUS_ADDRESS";
    public static final String EXTRA_TIMESTAMP =
            "com.benny.openlauncher.extra.SMS_STATUS_TIMESTAMP";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!ACTION_SMS_SENT_STATUS.equals(intent.getAction())) return;
        if (getResultCode() == Activity.RESULT_OK) return;

        String address = intent.getStringExtra(EXTRA_ADDRESS);
        String clean = address == null ? "" : address.trim();
        if (!KidsCommunicationPolicy.isValidNumber(clean)) {
            clean = clean.length() > 64 ? clean.substring(0, 64) : clean;
        }
        long timestamp = intent.getLongExtra(EXTRA_TIMESTAMP, 0L);
        if (timestamp <= 0L) timestamp = System.currentTimeMillis();

        DatabaseHelper database = null;
        try {
            database = new DatabaseHelper(context);
            database.logKidPhoneEvent("sms_send_failed", clean, timestamp, "out");
        } catch (RuntimeException ignored) {
            // Status handling must never crash the receiver.
        } finally {
            if (database != null) database.close();
        }
        try {
            KidsSmsNotifications.notifySmsSendFailed(context);
        } catch (RuntimeException ignored) { }
    }
}

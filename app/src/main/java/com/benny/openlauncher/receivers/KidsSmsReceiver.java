package com.benny.openlauncher.receivers;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsCommsUtils;
import com.benny.openlauncher.util.KidsCommunicationPolicy;
import com.benny.openlauncher.util.KidsDefaultSmsRole;

import java.util.List;

/**
 * Stores locally received SMS only when the parent enabled SMS/inbound SMS and
 * the sender is permitted by the current allowlist/blocklist policy.
 */
public final class KidsSmsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!"android.provider.Telephony.SMS_RECEIVED".equals(intent.getAction())) return;
        // While KidsHome is the default SMS app, SMS_DELIVER owns delivery and storage.
        if (KidsDefaultSmsRole.isHeld(context)) return;

        DatabaseHelper database = null;
        try {
            if (!KidsCommsUtils.hasPermission(context, Manifest.permission.RECEIVE_SMS)
                    || !KidsCommsUtils.hasPermission(context, Manifest.permission.READ_SMS)) {
                return;
            }
            database = new DatabaseHelper(context);
            if (!database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false)
                    || !database.isKidCommEnabled(
                            DatabaseHelper.COMM_SMS_INBOUND_ENABLED, false)) {
                return;
            }

            String sender = null;
            StringBuilder body = new StringBuilder();
            long timestamp = System.currentTimeMillis();
            if (Build.VERSION.SDK_INT >= 19) {
                SmsMessage[] messages = Telephony.Sms.Intents.getMessagesFromIntent(intent);
                if (messages != null) {
                    for (SmsMessage message : messages) {
                        if (message == null) continue;
                        if (sender == null) {
                            sender = message.getOriginatingAddress();
                            timestamp = messageTimestamp(message);
                        }
                        String part = message.getMessageBody();
                        if (part != null) body.append(part);
                    }
                }
            } else {
                Object[] pdus = intent.getExtras() == null ? null
                        : (Object[]) intent.getExtras().get("pdus");
                if (pdus != null) {
                    for (Object pdu : pdus) {
                        if (!(pdu instanceof byte[])) continue;
                        SmsMessage message = SmsMessage.createFromPdu((byte[]) pdu);
                        if (message == null) continue;
                        if (sender == null) {
                            sender = message.getOriginatingAddress();
                            timestamp = messageTimestamp(message);
                        }
                        String part = message.getMessageBody();
                        if (part != null) body.append(part);
                    }
                }
            }
            if (sender == null || body.length() == 0) return;

            List<String> allowed = KidsCommsUtils.numbers(database.getKidAllowedContacts());
            List<String> blocked = KidsCommsUtils.numbers(database.getKidBlockedContacts());
            if (!KidsCommunicationPolicy.isAllowed(sender, database.getKidContactMode(),
                    allowed, blocked)) {
                database.logKidPhoneEvent("sms_blocked_incoming", sender,
                        timestamp, "in");
                return;
            }
            database.saveKidSmsMessage(
                    KidsCommunicationPolicy.conversationKey(sender),
                    "in", body.toString(), timestamp);
            database.logKidPhoneEvent("sms_incoming", sender, timestamp, "in");
        } catch (RuntimeException ignored) {
            // Incoming SMS handling must never crash the receiver.
        } finally {
            if (database != null) database.close();
        }
    }

    private static long messageTimestamp(SmsMessage message) {
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                return message.getTimestampMillis();
            } catch (RuntimeException ignored) { }
        }
        return System.currentTimeMillis();
    }
}

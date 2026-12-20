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
import com.benny.openlauncher.util.KidsSmsDeliveryPolicy;
import com.benny.openlauncher.util.KidsSmsNotifications;
import com.benny.openlauncher.util.KidsTelephonyStore;

import java.util.List;

/**
 * Handles {@code SMS_DELIVER} while KidsHome holds the default SMS/MMS role (API 21+).
 *
 * <p>Allowed senders are stored locally, written to the Telephony provider and announced with a
 * privacy-respecting notification. Blocked senders go only to the parent-only quarantine. If the
 * parent disabled SMS or inbound SMS while the role is still held, every incoming SMS is passed
 * through to the provider with a generic notification. When the role is not held this receiver
 * does nothing (observer mode in {@link KidsSmsReceiver} stays active).</p>
 */
public final class KidsSmsDeliverReceiver extends BroadcastReceiver {
    private static final String ACTION_SMS_DELIVER = "android.provider.Telephony.SMS_DELIVER";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!ACTION_SMS_DELIVER.equals(intent.getAction())) return;
        if (!KidsDefaultSmsRole.isHeld(context)) return;

        DatabaseHelper database = null;
        try {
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
                            long messageTime = messageTimestamp(message);
                            if (messageTime > 0L) timestamp = messageTime;
                        }
                        String part = message.getMessageBody();
                        if (part != null) body.append(part);
                    }
                }
            }
            if (body.length() == 0) return;
            String cleanSender = sender == null ? "" : sender.trim();

            database = new DatabaseHelper(context);
            boolean smsEnabled = database.isKidCommEnabled(
                    DatabaseHelper.COMM_SMS_ENABLED, false);
            boolean inboundEnabled = database.isKidCommEnabled(
                    DatabaseHelper.COMM_SMS_INBOUND_ENABLED, false);
            List<String> allowed = KidsCommsUtils.numbers(database.getKidAllowedContacts());
            List<String> blocked = KidsCommsUtils.numbers(database.getKidBlockedContacts());
            boolean senderAllowed = KidsCommunicationPolicy.isValidNumber(cleanSender)
                    && KidsCommunicationPolicy.isAllowed(cleanSender,
                    database.getKidContactMode(), allowed, blocked);

            int decision = KidsSmsDeliveryPolicy.decide(true, smsEnabled, inboundEnabled,
                    senderAllowed);
            if (decision == KidsSmsDeliveryPolicy.DECISION_IGNORE) return;
            String messageBody = body.toString();

            if (decision == KidsSmsDeliveryPolicy.DECISION_ALLOW) {
                boolean validSender = KidsCommunicationPolicy.isValidNumber(cleanSender);
                if (validSender) {
                    database.saveKidSmsMessage(
                            KidsCommunicationPolicy.conversationKey(cleanSender),
                            "in", messageBody, timestamp);
                }
                database.logKidPhoneEvent("sms_incoming", cleanSender, timestamp, "in");
                if (KidsSmsDeliveryPolicy.shouldWriteProvider(decision)) {
                    if (KidsTelephonyStore.insertSmsInbox(context, cleanSender, messageBody,
                            timestamp, false) == null) {
                        database.logKidPhoneEvent("sms_provider_failed", cleanSender,
                                timestamp, "in");
                    }
                }
                if (KidsSmsDeliveryPolicy.shouldNotifyChild(decision)) {
                    KidsSmsNotifications.notifyAllowedSms(context, cleanSender, timestamp);
                }
            } else if (decision == KidsSmsDeliveryPolicy.DECISION_QUARANTINE) {
                database.insertKidSmsQuarantineSms(cleanSender, messageBody, timestamp,
                        KidsSmsDeliveryPolicy.REASON_BLOCKED_SENDER);
                database.logKidPhoneEvent("sms_blocked_incoming", cleanSender, timestamp, "in");
            } else if (decision == KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH) {
                if (KidsTelephonyStore.insertSmsInbox(context, cleanSender, messageBody,
                        timestamp, false) == null) {
                    database.logKidPhoneEvent("sms_pass_through_failed", cleanSender,
                            timestamp, "in");
                    KidsSmsNotifications.notifyPassThroughStoreFailed(context);
                } else {
                    database.logKidPhoneEvent("sms_pass_through", cleanSender, timestamp, "in");
                    KidsSmsNotifications.notifyPassThrough(context, false);
                }
            }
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

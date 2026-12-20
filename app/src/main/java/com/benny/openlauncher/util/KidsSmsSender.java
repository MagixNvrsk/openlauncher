package com.benny.openlauncher.util;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.telephony.SmsManager;

import com.benny.openlauncher.receivers.KidsSmsStatusReceiver;

/**
 * Sends an SMS through {@link SmsManager} with an explicit one-shot status PendingIntent.
 * Immediate failures are reported by throwing {@link RuntimeException}; asynchronous radio
 * failures are delivered to the non-exported {@link KidsSmsStatusReceiver}.
 */
public final class KidsSmsSender {
    private KidsSmsSender() { }

    public static void sendTextMessage(Context context, String address, String body,
                                       long timestampMs) {
        PendingIntent sentIntent = null;
        if (context != null) {
            try {
                Intent status = new Intent(context, KidsSmsStatusReceiver.class);
                status.setAction(KidsSmsStatusReceiver.ACTION_SMS_SENT_STATUS);
                status.putExtra(KidsSmsStatusReceiver.EXTRA_ADDRESS,
                        address == null ? "" : address);
                status.putExtra(KidsSmsStatusReceiver.EXTRA_TIMESTAMP, timestampMs);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
                sentIntent = PendingIntent.getBroadcast(context,
                        (int) (timestampMs & 0x7fffffff), status, flags);
            } catch (RuntimeException ignored) {
                sentIntent = null;
            }
        }
        SmsManager.getDefault().sendTextMessage(address, null, body, sentIntent, null);
    }
}

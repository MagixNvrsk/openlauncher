package com.benny.openlauncher.service;

import android.Manifest;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsCommsUtils;
import com.benny.openlauncher.util.KidsCommunicationPolicy;
import com.benny.openlauncher.util.KidsDefaultSmsRole;
import com.benny.openlauncher.util.KidsSmsSender;
import com.benny.openlauncher.util.KidsSmsUriParser;
import com.benny.openlauncher.util.KidsTelephonyStore;

import java.util.List;

/**
 * Handles {@code RESPOND_VIA_MESSAGE} quick replies from the system dialer while KidsHome is the
 * default SMS app. Sending stays subject to the same contact policy and SMS switch as the internal
 * conversation; MMS replies are not supported and are ignored.
 */
public final class KidsRespondViaMessageService extends Service {
    private static final String ACTION_RESPOND_VIA_MESSAGE =
            "android.intent.action.RESPOND_VIA_MESSAGE";
    private static final String EXTRA_SMS_BODY = "sms_body";

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            if (intent != null && ACTION_RESPOND_VIA_MESSAGE.equals(intent.getAction())) {
                handle(intent);
            }
        } catch (RuntimeException ignored) {
            // Quick reply handling must never crash the service.
        } finally {
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    private void handle(Intent intent) {
        // Quick replies are only handled while KidsHome actually holds the default SMS role.
        if (!KidsDefaultSmsRole.isHeld(this)) return;
        KidsSmsUriParser.Result parsed = KidsSmsUriParser.parse(intent.getDataString(),
                intent.getStringExtra(EXTRA_SMS_BODY),
                intent.getStringExtra(Intent.EXTRA_TEXT));
        // MMS quick replies are unsupported and must never be sent as SMS content.
        if (!parsed.isSuccess() || parsed.isMms()) return;
        String body = parsed.body.trim();
        if (body.length() == 0) return;

        DatabaseHelper database = null;
        try {
            database = new DatabaseHelper(this);
            if (!database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false)) return;
            List<String> allowed = KidsCommsUtils.numbers(database.getKidAllowedContacts());
            List<String> blocked = KidsCommsUtils.numbers(database.getKidBlockedContacts());
            if (!KidsCommunicationPolicy.isAllowed(parsed.destination,
                    database.getKidContactMode(), allowed, blocked)) {
                database.logKidPhoneEvent("sms_blocked", parsed.destination,
                        System.currentTimeMillis(), "out");
                return;
            }
            if (!KidsCommsUtils.isTelephonyAvailable(this)) return;
            if (KidsCommsUtils.isSimAbsentOrNotReady(this)) return;
            if (!KidsCommsUtils.hasPermission(this, Manifest.permission.SEND_SMS)) return;
            long now = System.currentTimeMillis();
            try {
                KidsSmsSender.sendTextMessage(this, parsed.destination, body, now);
            } catch (RuntimeException error) {
                database.logKidPhoneEvent("sms_send_failed", parsed.destination,
                        now, "out");
                return;
            }
            database.saveKidSmsMessage(KidsCommunicationPolicy.conversationKey(
                    parsed.destination), "out", body, now);
            database.logKidPhoneEvent("sms_outgoing", parsed.destination, now, "out");
            if (KidsDefaultSmsRole.isHeld(this)) {
                KidsTelephonyStore.insertSmsSent(this, parsed.destination, body, now);
            }
        } finally {
            if (database != null) database.close();
        }
    }
}

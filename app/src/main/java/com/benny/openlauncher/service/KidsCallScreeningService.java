package com.benny.openlauncher.service;

import android.annotation.TargetApi;
import android.net.Uri;
import android.os.Build;
import android.telecom.Call;
import android.telecom.CallScreeningService;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsCommsUtils;
import com.benny.openlauncher.util.KidsCommunicationPolicy;

/**
 * API 24+ optional call screening: rejects/silences incoming calls from numbers
 * disallowed by the parent policy when Android has granted KidsHome the
 * call-screening role/default.
 */
@TargetApi(24)
public final class KidsCallScreeningService extends CallScreeningService {
    @Override
    public void onScreenCall(Call.Details callDetails) {
        // API 29+ also reports outgoing calls here. respondToCall is ignored for
        // them, so forward an allow response without mislabelling the event.
        if (Build.VERSION.SDK_INT >= 29 && callDetails != null
                && callDetails.getCallDirection() != Call.Details.DIRECTION_INCOMING) {
            respondToCall(callDetails, new CallScreeningService.CallResponse.Builder().build());
            return;
        }
        boolean allowed = true;
        DatabaseHelper database = null;
        try {
            database = new DatabaseHelper(this);
            if (database.isKidCommEnabled(DatabaseHelper.COMM_CALLS_ENABLED, false)) {
                String number = null;
                Uri handle = callDetails == null ? null : callDetails.getHandle();
                if (handle != null && "tel".equals(handle.getScheme())) {
                    number = handle.getSchemeSpecificPart();
                }
                allowed = KidsCommunicationPolicy.isAllowed(number,
                        database.getKidContactMode(),
                        KidsCommsUtils.numbers(database.getKidAllowedContacts()),
                        KidsCommsUtils.numbers(database.getKidBlockedContacts()));
                if (!allowed) {
                    database.logKidPhoneEvent("call_blocked_incoming",
                            number == null ? "unknown" : number,
                            System.currentTimeMillis(), "in");
                }
            }
        } catch (RuntimeException ignored) {
            // Fail open on unexpected errors so emergency/system calls are not harmed.
            allowed = true;
        } finally {
            if (database != null) database.close();
        }

        CallScreeningService.CallResponse.Builder response =
                new CallScreeningService.CallResponse.Builder();
        if (!allowed) {
            response.setDisallowCall(true);
            response.setRejectCall(true);
            response.setSkipCallLog(false);
            response.setSkipNotification(true);
        }
        respondToCall(callDetails, response.build());
    }
}

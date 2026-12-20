package com.benny.openlauncher.util;

/**
 * Pure state machine for incoming SMS/MMS handling while KidsHome holds the default SMS role.
 *
 * <p>Rules (KIDSHOME_SPEC.md 12.4-12.5): while the role is not held default delivery must do
 * nothing; while the role is held but SMS or inbound SMS is disabled for the child, every incoming
 * message is passed through to the system provider with filtering suspended; otherwise allowed
 * senders are delivered normally and disallowed senders go to the parent-only quarantine.</p>
 */
public final class KidsSmsDeliveryPolicy {
    public static final int DECISION_IGNORE = 0;
    public static final int DECISION_ALLOW = 1;
    public static final int DECISION_QUARANTINE = 2;
    public static final int DECISION_PASS_THROUGH = 3;

    public static final String REASON_BLOCKED_SENDER = "blocked_sender";
    public static final String REASON_PASS_THROUGH_SMS_DISABLED = "pass_through_sms_disabled";
    public static final String REASON_PASS_THROUGH_INBOUND_DISABLED = "pass_through_inbound_disabled";

    private KidsSmsDeliveryPolicy() { }

    public static int decide(boolean roleHeld, boolean smsEnabled, boolean inboundEnabled,
                             boolean senderAllowed) {
        if (!roleHeld) return DECISION_IGNORE;
        if (!smsEnabled || !inboundEnabled) return DECISION_PASS_THROUGH;
        return senderAllowed ? DECISION_ALLOW : DECISION_QUARANTINE;
    }

    public static boolean shouldWriteProvider(int decision) {
        return decision == DECISION_ALLOW || decision == DECISION_PASS_THROUGH;
    }

    public static boolean shouldNotifyChild(int decision) {
        return decision == DECISION_ALLOW || decision == DECISION_PASS_THROUGH;
    }

    public static boolean shouldSaveLocalConversation(int decision) {
        return decision == DECISION_ALLOW;
    }

    public static String passThroughReason(boolean smsEnabled, boolean inboundEnabled) {
        if (!smsEnabled) return REASON_PASS_THROUGH_SMS_DISABLED;
        if (!inboundEnabled) return REASON_PASS_THROUGH_INBOUND_DISABLED;
        return "";
    }
}

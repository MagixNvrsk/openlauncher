package com.benny.openlauncher.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class KidsSmsDeliveryPolicyTest {
    @Test public void roleNotHeldAlwaysIgnores() {
        assertEquals(KidsSmsDeliveryPolicy.DECISION_IGNORE,
                KidsSmsDeliveryPolicy.decide(false, true, true, true));
        assertEquals(KidsSmsDeliveryPolicy.DECISION_IGNORE,
                KidsSmsDeliveryPolicy.decide(false, true, true, false));
        assertEquals(KidsSmsDeliveryPolicy.DECISION_IGNORE,
                KidsSmsDeliveryPolicy.decide(false, false, false, true));
        assertEquals(KidsSmsDeliveryPolicy.DECISION_IGNORE,
                KidsSmsDeliveryPolicy.decide(false, false, false, false));
    }

    @Test public void roleHeldWithSmsAndInboundEnabledFiltersBySender() {
        assertEquals(KidsSmsDeliveryPolicy.DECISION_ALLOW,
                KidsSmsDeliveryPolicy.decide(true, true, true, true));
        assertEquals(KidsSmsDeliveryPolicy.DECISION_QUARANTINE,
                KidsSmsDeliveryPolicy.decide(true, true, true, false));
    }

    @Test public void disabledSmsUnderHeldRolePassesEverythingThrough() {
        assertEquals(KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH,
                KidsSmsDeliveryPolicy.decide(true, false, true, true));
        assertEquals(KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH,
                KidsSmsDeliveryPolicy.decide(true, false, true, false));
        assertEquals(KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH,
                KidsSmsDeliveryPolicy.decide(true, false, false, false));
    }

    @Test public void disabledInboundUnderHeldRolePassesEverythingThrough() {
        assertEquals(KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH,
                KidsSmsDeliveryPolicy.decide(true, true, false, true));
        assertEquals(KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH,
                KidsSmsDeliveryPolicy.decide(true, true, false, false));
    }

    @Test public void providerAndNotificationsFollowDecision() {
        assertTrue(KidsSmsDeliveryPolicy.shouldWriteProvider(
                KidsSmsDeliveryPolicy.DECISION_ALLOW));
        assertTrue(KidsSmsDeliveryPolicy.shouldWriteProvider(
                KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH));
        assertFalse(KidsSmsDeliveryPolicy.shouldWriteProvider(
                KidsSmsDeliveryPolicy.DECISION_QUARANTINE));
        assertFalse(KidsSmsDeliveryPolicy.shouldWriteProvider(
                KidsSmsDeliveryPolicy.DECISION_IGNORE));

        assertTrue(KidsSmsDeliveryPolicy.shouldNotifyChild(
                KidsSmsDeliveryPolicy.DECISION_ALLOW));
        assertTrue(KidsSmsDeliveryPolicy.shouldNotifyChild(
                KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH));
        assertFalse(KidsSmsDeliveryPolicy.shouldNotifyChild(
                KidsSmsDeliveryPolicy.DECISION_QUARANTINE));
        assertFalse(KidsSmsDeliveryPolicy.shouldNotifyChild(
                KidsSmsDeliveryPolicy.DECISION_IGNORE));
    }

    @Test public void localConversationIsSavedOnlyForAllowedMessages() {
        assertTrue(KidsSmsDeliveryPolicy.shouldSaveLocalConversation(
                KidsSmsDeliveryPolicy.DECISION_ALLOW));
        assertFalse(KidsSmsDeliveryPolicy.shouldSaveLocalConversation(
                KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH));
        assertFalse(KidsSmsDeliveryPolicy.shouldSaveLocalConversation(
                KidsSmsDeliveryPolicy.DECISION_QUARANTINE));
        assertFalse(KidsSmsDeliveryPolicy.shouldSaveLocalConversation(
                KidsSmsDeliveryPolicy.DECISION_IGNORE));
    }

    @Test public void passThroughReasonPrioritizesDisabledSms() {
        assertEquals(KidsSmsDeliveryPolicy.REASON_PASS_THROUGH_SMS_DISABLED,
                KidsSmsDeliveryPolicy.passThroughReason(false, true));
        assertEquals(KidsSmsDeliveryPolicy.REASON_PASS_THROUGH_SMS_DISABLED,
                KidsSmsDeliveryPolicy.passThroughReason(false, false));
        assertEquals(KidsSmsDeliveryPolicy.REASON_PASS_THROUGH_INBOUND_DISABLED,
                KidsSmsDeliveryPolicy.passThroughReason(true, false));
        assertEquals("", KidsSmsDeliveryPolicy.passThroughReason(true, true));
    }

    @Test public void decisionsAndReasonsAreDistinct() {
        assertNotEquals(KidsSmsDeliveryPolicy.DECISION_IGNORE,
                KidsSmsDeliveryPolicy.DECISION_ALLOW);
        assertNotEquals(KidsSmsDeliveryPolicy.DECISION_ALLOW,
                KidsSmsDeliveryPolicy.DECISION_QUARANTINE);
        assertNotEquals(KidsSmsDeliveryPolicy.DECISION_QUARANTINE,
                KidsSmsDeliveryPolicy.DECISION_PASS_THROUGH);
        assertNotEquals(KidsSmsDeliveryPolicy.REASON_BLOCKED_SENDER,
                KidsSmsDeliveryPolicy.REASON_PASS_THROUGH_SMS_DISABLED);
        assertNotEquals(KidsSmsDeliveryPolicy.REASON_PASS_THROUGH_SMS_DISABLED,
                KidsSmsDeliveryPolicy.REASON_PASS_THROUGH_INBOUND_DISABLED);
    }
}

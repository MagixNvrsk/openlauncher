package com.benny.openlauncher.util;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class KidsMmsQuarantinePolicyTest {
    @Test public void mmsExpiryIsOnlyActiveForPositiveExpiry() {
        assertFalse(KidsMmsQuarantinePolicy.isExpired(0L, 1000L));
        assertFalse(KidsMmsQuarantinePolicy.isExpired(-5L, 1000L));
        assertFalse(KidsMmsQuarantinePolicy.isExpired(1001L, 1000L));
        assertTrue(KidsMmsQuarantinePolicy.isExpired(1000L, 1000L));
        assertTrue(KidsMmsQuarantinePolicy.isExpired(999L, 1000L));
    }

    @Test public void staleDownloadRequiresDownloadingStateAndPositiveTimeout() {
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                DatabaseHelper.QUARANTINE_STATE_NONE, 10L, 1000L, 100L));
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                DatabaseHelper.QUARANTINE_STATE_DOWNLOADED, 10L, 1000L, 100L));
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                DatabaseHelper.QUARANTINE_STATE_FAILED, 10L, 1000L, 100L));
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                DatabaseHelper.QUARANTINE_STATE_EXPIRED, 10L, 1000L, 100L));
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                DatabaseHelper.QUARANTINE_STATE_DOWNLOADING, 10L, 1000L, 0L));
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                null, 10L, 1000L, 100L));
    }

    @Test public void downloadWithoutStartTimestampIsImmediatelyStale() {
        assertTrue(KidsMmsQuarantinePolicy.isStaleDownload(
                DatabaseHelper.QUARANTINE_STATE_DOWNLOADING, 0L, 1000L, 100L));
        assertTrue(KidsMmsQuarantinePolicy.isStaleDownload(
                DatabaseHelper.QUARANTINE_STATE_DOWNLOADING, -1L, 1000L, 100L));
    }

    @Test public void downloadTimesOutStrictlyAfterTimeout() {
        String downloading = DatabaseHelper.QUARANTINE_STATE_DOWNLOADING;
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                downloading, 1000L, 1000L, 100L));
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                downloading, 1000L, 1050L, 100L));
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                downloading, 1000L, 1100L, 100L));
        assertTrue(KidsMmsQuarantinePolicy.isStaleDownload(
                downloading, 1000L, 1101L, 100L));
        assertTrue(KidsMmsQuarantinePolicy.isStaleDownload(
                downloading, 1000L,
                1000L + KidsMmsQuarantinePolicy.DOWNLOAD_TIMEOUT_MS + 1L,
                KidsMmsQuarantinePolicy.DOWNLOAD_TIMEOUT_MS));
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                downloading, 1000L,
                1000L + KidsMmsQuarantinePolicy.DOWNLOAD_TIMEOUT_MS,
                KidsMmsQuarantinePolicy.DOWNLOAD_TIMEOUT_MS));
    }

    @Test public void futureStartTimestampIsNotStaleYet() {
        assertFalse(KidsMmsQuarantinePolicy.isStaleDownload(
                DatabaseHelper.QUARANTINE_STATE_DOWNLOADING, 2000L, 1000L, 100L));
    }

    @Test public void duplicatePushWindowIsInclusiveAndBoundaryChecked() {
        assertFalse(KidsMmsQuarantinePolicy.isDuplicatePush(0L, 1000L, 500L));
        assertFalse(KidsMmsQuarantinePolicy.isDuplicatePush(-1L, 1000L, 500L));
        assertFalse(KidsMmsQuarantinePolicy.isDuplicatePush(100L, 1000L, 0L));
        assertFalse(KidsMmsQuarantinePolicy.isDuplicatePush(100L, 1000L, -5L));
        assertFalse(KidsMmsQuarantinePolicy.isDuplicatePush(2000L, 1000L, 500L));
        assertTrue(KidsMmsQuarantinePolicy.isDuplicatePush(1000L, 1000L, 500L));
        assertTrue(KidsMmsQuarantinePolicy.isDuplicatePush(500L, 1000L, 500L));
        assertFalse(KidsMmsQuarantinePolicy.isDuplicatePush(499L, 1000L, 500L));
        assertTrue(KidsMmsQuarantinePolicy.isDuplicatePush(
                5000L, 5000L + KidsMmsQuarantinePolicy.PUSH_DEDUP_WINDOW_MS / 2,
                KidsMmsQuarantinePolicy.PUSH_DEDUP_WINDOW_MS));
    }
}

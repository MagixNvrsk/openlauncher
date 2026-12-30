package com.benny.openlauncher.util;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;

import com.benny.openlauncher.service.KidsSyncJobService;

/**
 * JobScheduler wiring for the stage 8 sync client: periodic sync at the chosen interval
 * (15/30/60/120/240 min), an immediate one-shot sync when KidsHome opens or a child asks
 * for extra time, and 30-second polling for up to 10 minutes after such a request.
 */
public final class KidsSyncScheduler {
    public static final int JOB_PERIODIC = 8301;
    public static final int JOB_NOW = 8302;
    public static final int JOB_POLL = 8303;
    private static final long OPEN_SYNC_THROTTLE_MS = 30_000L;

    private KidsSyncScheduler() { }

    private static JobScheduler scheduler(Context context) {
        return (JobScheduler) context.getApplicationContext()
                .getSystemService(Context.JOB_SCHEDULER_SERVICE);
    }

    private static ComponentName component(Context context) {
        return new ComponentName(context.getApplicationContext(), KidsSyncJobService.class);
    }

    public static void cancelAll(Context context) {
        JobScheduler jobs = scheduler(context);
        if (jobs == null) return;
        jobs.cancel(JOB_PERIODIC);
        jobs.cancel(JOB_NOW);
        jobs.cancel(JOB_POLL);
    }

    public static void schedulePeriodic(Context context) {
        JobScheduler jobs = scheduler(context);
        if (jobs == null) return;
        DatabaseHelper db = new DatabaseHelper(context);
        try {
            if (!KidsSyncManager.isEnrolled(db)) {
                jobs.cancel(JOB_PERIODIC);
                jobs.cancel(JOB_NOW);
                jobs.cancel(JOB_POLL);
                return;
            }
            long intervalMs = Math.max(15, db.getKidSyncIntervalMinutes()) * 60_000L;
            JobInfo job = new JobInfo.Builder(JOB_PERIODIC, component(context))
                    .setPeriodic(intervalMs)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build();
            jobs.schedule(job);
        } finally {
            db.close();
        }
    }

    public static void requestImmediateSync(Context context) {
        JobScheduler jobs = scheduler(context);
        if (jobs == null) return;
        DatabaseHelper db = new DatabaseHelper(context);
        try {
            if (!KidsSyncManager.isEnrolled(db)) return;
        } finally {
            db.close();
        }
        JobInfo job = new JobInfo.Builder(JOB_NOW, component(context))
                .setMinimumLatency(0L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build();
        jobs.schedule(job);
    }

    public static void schedulePoll(Context context) {
        JobScheduler jobs = scheduler(context);
        if (jobs == null) return;
        DatabaseHelper db = new DatabaseHelper(context);
        try {
            if (!KidsSyncManager.isEnrolled(db)) return;
        } finally {
            db.close();
        }
        JobInfo job = new JobInfo.Builder(JOB_POLL, component(context))
                .setMinimumLatency(KidsSyncPolicy.POLL_INTERVAL_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build();
        jobs.schedule(job);
    }

    /** Called when KidsHome opens: keeps the periodic job and requests a throttled sync. */
    public static void onHomeOpened(Context context) {
        schedulePeriodic(context);
        JobScheduler jobs = scheduler(context);
        if (jobs == null) return;
        DatabaseHelper db = new DatabaseHelper(context);
        try {
            if (!KidsSyncManager.isEnrolled(db)) return;
            long now = System.currentTimeMillis();
            if (now - db.getKidLastSyncAt() < OPEN_SYNC_THROTTLE_MS) return;
        } finally {
            db.close();
        }
        JobInfo job = new JobInfo.Builder(JOB_NOW, component(context))
                .setMinimumLatency(0L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build();
        jobs.schedule(job);
    }
}

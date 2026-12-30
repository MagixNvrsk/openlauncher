package com.benny.openlauncher.service;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.Handler;
import android.os.Looper;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsSyncManager;
import com.benny.openlauncher.util.KidsSyncScheduler;

/** Runs one stage 8 sync cycle off the main thread for JobScheduler. */
public final class KidsSyncJobService extends JobService {
    private Thread worker;

    @Override
    public boolean onStartJob(final JobParameters params) {
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                boolean needPoll = false;
                try {
                    DatabaseHelper db = new DatabaseHelper(getApplicationContext());
                    try {
                        KidsSyncManager.syncOnce(getApplicationContext(), db);
                        needPoll = KidsSyncManager.hasRecentPendingRequests(db);
                    } finally {
                        db.close();
                    }
                } catch (RuntimeException ignored) {
                    // Sync failures are recorded in kid_remote_settings; the job just ends.
                }
                final boolean schedulePoll = needPoll;
                final boolean periodic = params.getJobId() == KidsSyncScheduler.JOB_PERIODIC;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        jobFinished(params, false);
                        if (periodic) {
                            KidsSyncScheduler.schedulePeriodic(getApplicationContext());
                        }
                        if (schedulePoll) {
                            KidsSyncScheduler.schedulePoll(getApplicationContext());
                        }
                    }
                });
            }
        }, "kids-sync");
        worker.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        if (worker != null) worker.interrupt();
        return true;
    }
}

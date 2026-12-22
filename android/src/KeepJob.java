package io.github.surmofficial.snowstake;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Android starts this every few hours, when there is a connection of the right kind, also while the app is closed */
public class KeepJob extends JobService {
    @Override public boolean onStartJob(JobParameters job) {
        Keep keep = Keep.in(this);
        boolean map = job.getJobId() == Keep.MAP;   // the rest of what the reader asked for
        if (map && !keep.waits()) return false;
        new Thread(() -> { boolean fine = keep.run(false); jobFinished(job, map ? keep.waits() : !fine); }).start();
        return true;
    }

    /** The connection went away or time is up: what has arrived stays, and it goes on from there next time */
    @Override public boolean onStopJob(JobParameters job) {
        Keep.in(this).stop();
        return true;
    }
}

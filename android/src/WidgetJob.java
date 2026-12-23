package io.github.surmofficial.snowstake;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Keeps the forecasts on the widgets up to date, also while the app is closed */
public class WidgetJob extends JobService {
    @Override public boolean onStartJob(JobParameters job) {
        WidgetData.WORK.execute(() -> jobFinished(job, !new WidgetData(this).refresh()));
        return true;
    }
    @Override public boolean onStopJob(JobParameters job) { return true; }
}

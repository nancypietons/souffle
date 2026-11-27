package fr.nancypietons.souffle;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Lancé par Android environ toutes les 15 minutes. */
public class DetectJob extends JobService {
    @Override
    public boolean onStartJob(final JobParameters params) {
        new Thread(() -> {
            try {
                Detector.check(getApplicationContext(), true);
            } catch (Exception ignored) {
            }
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}

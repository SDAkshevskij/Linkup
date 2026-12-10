package io.linkup.app;

import android.app.Application;
import androidx.annotation.NonNull;
import androidx.work.Configuration;

public final class LinkUpApplication extends Application implements Configuration.Provider {
    static final int FIRST_WORKFLOW_JOB=20_000;
    static final int LAST_WORKFLOW_JOB=29_999;

    @NonNull @Override public Configuration getWorkManagerConfiguration() {
        return new Configuration.Builder()
                .setJobSchedulerJobIdRange(FIRST_WORKFLOW_JOB,LAST_WORKFLOW_JOB)
                .build();
    }
}

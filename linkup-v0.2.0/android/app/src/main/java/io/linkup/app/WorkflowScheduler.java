package io.linkup.app;

import android.content.Context;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.Operation;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import java.util.concurrent.TimeUnit;

/** OpenRing's battery scheduler boundary over WorkManager's persistent periodic jobs. */
public final class WorkflowScheduler {
    private WorkflowScheduler() {}

    public static Operation ensure(Context context,String scope,String id,String version,int minutes) {
        var request=new PeriodicWorkRequest.Builder(WorkflowScheduledWorker.class,minutes,TimeUnit.MINUTES)
                .setInputData(input(scope,id,version))
                .setInitialDelay(minutes,TimeUnit.MINUTES)
                .build();
        return WorkManager.getInstance(context).enqueueUniquePeriodicWork(name(id,version),ExistingPeriodicWorkPolicy.KEEP,request);
    }

    public static void cancel(Context context,String id,String version) {
        WorkManager.getInstance(context).cancelUniqueWork(name(id,version));
    }

    static Data input(String scope,String id,String version) {
        return new Data.Builder().putString("scope",scope).putString("scriptId",id).putString("version",version).build();
    }

    static String name(String id,String version) { return "linkup_workflow_"+id+"_"+version; }
}

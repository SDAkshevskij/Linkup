package io.linkup.app;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import io.linkup.app.agent.AgentAccounts;
import io.linkup.engine.DonorRun;
import io.linkup.workflows.WorkflowLibrary;

/** Adapts the OpenRing scheduled execution path to the host's approval and native tool broker. */
public final class WorkflowScheduledWorker extends Worker {
    public WorkflowScheduledWorker(@NonNull Context app,@NonNull WorkerParameters parameters) { super(app,parameters); }

    @NonNull @Override public Result doWork() {
        String scope=getInputData().getString("scope");
        String id=getInputData().getString("scriptId");
        String version=getInputData().getString("version");
        if (scope==null || id==null || version==null) return Result.failure();
        Context context=getApplicationContext();
        try (WorkflowLibrary workflows=new WorkflowLibrary(context,scope)) {
            String source=workflows.scheduledSource(id,version);
            if (source==null) {
                WorkflowScheduler.cancel(context,id,version);
                return Result.success();
            }
            DonorRun.TaskGrant current=() -> !isStopped() && AgentAccounts.isCurrentWorkflowScope(context,scope)
                    && source.equals(workflows.scheduledSource(id,version));
            if (!current.current()) return Result.success();
            String output;
            try (Collector collector=new Collector(context)) {
                output=DonorRun.runLocal(context,source,current,step -> {},collector::agentSummary);
            } catch (IllegalStateException | IllegalArgumentException interrupted) {
                output=null;
            }
            if (current.current()) workflows.recordSchedule(id,version,output);
            return Result.success();
        } catch (RuntimeException unavailable) {
            return Result.failure();
        }
    }
}

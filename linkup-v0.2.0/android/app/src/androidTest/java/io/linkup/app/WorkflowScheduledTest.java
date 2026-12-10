package io.linkup.app;

import android.app.job.JobScheduler;
import android.content.Context;
import android.os.Build;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import io.linkup.workflows.WorkflowLibrary;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class WorkflowScheduledTest {
    @Test public void actualWorkManagerJobRecordsAResultForOnlyTheScheduledVersion() throws Exception {
        Context context=ApplicationProvider.getApplicationContext();
        WorkManager manager=WorkManager.getInstance(context);
        String scope="device-local";
        String steps="""
                [{"type":"tool","params":{"name":"device_time","save":"clock"}},
                 {"type":"output","params":{"variable":"clock"}}]
                """;
        try (WorkflowLibrary workflows=new WorkflowLibrary(context,scope)) {
            var saved=workflows.save("","","Scheduled clock",steps);
            String id=saved.getString("id");
            String version=saved.getString("version");
            workflows.approve(id,version,saved.getString("digest"));
            var schedule=workflows.schedule(id,version,15);
            version=schedule.getString("version");
            String scheduledVersion=version;
            try {
                var name=WorkflowScheduler.name(id,version);
                WorkflowScheduler.ensure(context,scope,id,version,15).getResult().get(10,TimeUnit.SECONDS);
                WorkflowScheduler.ensure(context,scope,id,version,15).getResult().get(10,TimeUnit.SECONDS);
                var jobs=manager.getWorkInfosForUniqueWork(name).get(10,TimeUnit.SECONDS);
                assertEquals(1,jobs.size());
                assertEquals(WorkInfo.State.ENQUEUED,jobs.get(0).getState());
                var scheduler=context.getSystemService(JobScheduler.class);
                var pending=Build.VERSION.SDK_INT>=34
                        ? scheduler.getPendingJobsInAllNamespaces().values().stream().flatMap(java.util.Collection::stream)
                        : scheduler.getAllPendingJobs().stream();
                assertTrue(pending
                        .filter(job->job.getService().getClassName().endsWith("SystemJobService"))
                        .anyMatch(job->job.getId()>=LinkUpApplication.FIRST_WORKFLOW_JOB
                                && job.getId()<=LinkUpApplication.LAST_WORKFLOW_JOB));
                runWorker(manager,scope,id,version);
                var receipt=find(workflows,id).getJSONObject("lastRun");
                assertTrue(receipt.getBoolean("success"));
                assertTrue(receipt.getJSONObject("result").has("local_time"));
                var disabled=workflows.schedule(id,version,0);
                version=disabled.getString("version");
                runWorker(manager,scope,id,scheduledVersion);
                assertFalse(find(workflows,id).has("lastRun"));
            } finally {
                WorkflowScheduler.cancel(context,id,scheduledVersion);
                workflows.delete(id,version);
            }
        }
    }

    private void runWorker(WorkManager manager,String scope,String id,String version) throws Exception {
        var request=new OneTimeWorkRequest.Builder(WorkflowScheduledWorker.class)
                .setInputData(WorkflowScheduler.input(scope,id,version)).build();
        manager.enqueue(request).getResult().get(10,TimeUnit.SECONDS);
        long deadline=android.os.SystemClock.elapsedRealtime()+12000;
        while (android.os.SystemClock.elapsedRealtime()<deadline) {
            var state=manager.getWorkInfoById(request.getId()).get(4,TimeUnit.SECONDS).getState();
            if (state.isFinished()) {
                assertEquals(WorkInfo.State.SUCCEEDED,state);
                return;
            }
            Thread.sleep(100);
        }
        fail("Scheduled worker did not finish");
    }

    private org.json.JSONObject find(WorkflowLibrary library,String id) throws Exception {
        var entries=library.list();
        for (int i=0;i<entries.length();i++) {
            var entry=entries.getJSONObject(i);
            if (id.equals(entry.getString("id"))) return entry;
        }
        throw new AssertionError("Workflow not found");
    }
}

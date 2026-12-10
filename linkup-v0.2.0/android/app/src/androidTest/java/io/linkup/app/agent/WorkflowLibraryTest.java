package io.linkup.app.agent;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import io.linkup.workflows.WorkflowLibrary;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class WorkflowLibraryTest {
    private static final String CLOCK="[{\"type\":\"tool\",\"params\":{\"name\":\"device_time\",\"save\":\"clock\"}},"
            +"{\"type\":\"output\",\"params\":{\"variable\":\"clock\"}}]";

    @Test public void revokesScheduledVersionWhenEdited() throws Exception {
        Context context=ApplicationProvider.getApplicationContext();
        try (WorkflowLibrary workflows=new WorkflowLibrary(context,"fixture-"+UUID.randomUUID())) {
            var draft=workflows.save("", "", "Local clock", CLOCK);
            String id=draft.getString("id");
            String version=draft.getString("version");
            assertThrows(IllegalStateException.class,()->workflows.schedule(id,version,15));
            workflows.approve(id,version,draft.getString("digest"));
            assertThrows(IllegalArgumentException.class,()->workflows.schedule(id,version,1));
            var scheduled=workflows.schedule(id,version,15);
            String scheduledVersion=scheduled.getString("version");
            assertEquals(15,scheduled.getInt("interval"));
            assertNull(workflows.scheduledSource(id,version));
            assertNotNull(workflows.scheduledSource(id,scheduledVersion));
            var edited=workflows.save(id,scheduledVersion,"Updated",CLOCK);
            assertEquals(0,edited.getInt("interval"));
            assertNull(workflows.scheduledSource(id,scheduledVersion));
            workflows.delete(id,edited.getString("version"));
        }
    }

    @Test public void persistsExactApprovalAndInvalidatesItOnEdit() throws Exception {
        Context context=ApplicationProvider.getApplicationContext();
        String scope="fixture-"+UUID.randomUUID();
        String id;
        String version;
        String digest;
        try (WorkflowLibrary workflows=new WorkflowLibrary(context,scope)) {
            var draft=workflows.save("", "", "Local clock", CLOCK);
            id=draft.getString("id");
            version=draft.getString("version");
            digest=draft.getString("digest");
            assertFalse(draft.getBoolean("approved"));
            assertThrows(IllegalStateException.class,()->workflows.approvedSource(id,version));
            assertThrows(IllegalStateException.class,()->workflows.approve(id,version,"stale"));
            assertTrue(workflows.approve(id,version,digest).getBoolean("approved"));
        }
        try (WorkflowLibrary other=new WorkflowLibrary(context,"fixture-"+UUID.randomUUID())) {
            assertEquals(0,other.list().length());
            assertThrows(IllegalStateException.class,()->other.approvedSource(id,version));
        }
        try (WorkflowLibrary workflows=new WorkflowLibrary(context,scope)) {
            assertTrue(workflows.approvedSource(id,version).contains("device_time"));
            var changed=workflows.save(id,version,"Local clock v2",CLOCK);
            assertFalse(changed.getBoolean("approved"));
            assertNotEquals(digest,changed.getString("digest"));
            assertThrows(IllegalStateException.class,()->workflows.approvedSource(id,version));
            assertThrows(IllegalStateException.class,()->workflows.save(id,version,"Stale",CLOCK));
            workflows.delete(id,changed.getString("version"));
            assertEquals(0,workflows.list().length());
        }
    }
}

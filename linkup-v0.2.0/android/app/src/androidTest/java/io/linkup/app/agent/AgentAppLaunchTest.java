package io.linkup.app.agent;

import android.content.Context;
import android.os.SystemClock;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import io.linkup.app.MainActivity;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AgentAppLaunchTest {
    @Test public void opensOnlyTheExactApprovedLauncherTarget() throws Exception {
        Context context=ApplicationProvider.getApplicationContext();
        assertThrows(IllegalArgumentException.class,()->AgentAppLaunch.prepare(context,"intent:#Intent;end"));
        assertThrows(IllegalArgumentException.class,()->AgentAppLaunch.prepare(context,"io.linkup.invalidfixture"));
        AgentAppLaunch launch=AgentAppLaunch.prepare(context,"com.android.settings");
        try (ActivityScenario<MainActivity> scenario=ActivityScenario.launch(MainActivity.class)) {
            var focused=new java.util.concurrent.atomic.AtomicBoolean();
            long focusDeadline=SystemClock.elapsedRealtime()+8000;
            do {
                scenario.onActivity(activity->focused.set(activity.hasWindowFocus()));
                if (!focused.get()) SystemClock.sleep(120);
            } while (!focused.get() && SystemClock.elapsedRealtime()<focusDeadline);
            assertTrue("LinkUp must hold focus to approve an external launch",focused.get());
            assertFalse(launch.matches("stale-request"));
            scenario.onActivity(activity->assertFalse(launch.approve(activity,"stale-request",() -> true)));
            assertTrue(launch.matches(launch.id()));
            scenario.onActivity(activity->assertTrue(launch.approve(activity,launch.id(),() -> true)));
            assertEquals("launch_requested",launch.result());
            assertFalse(launch.matches(launch.id()));
            var automation=InstrumentationRegistry.getInstrumentation().getUiAutomation();
            long deadline=SystemClock.elapsedRealtime()+8000;
            boolean reached=false;
            while (SystemClock.elapsedRealtime()<deadline) {
                var root=automation.getRootInActiveWindow();
                if (root!=null && root.getPackageName()!=null && "com.android.settings".contentEquals(root.getPackageName())) {
                    reached=true;
                    break;
                }
                SystemClock.sleep(120);
            }
            assertTrue("Approved launcher target appeared in Android",reached);
            try (var input=new android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("input keyevent KEYCODE_BACK"))) {
                input.readAllBytes();
            }
        }
    }

    @Test public void neverRunsAfterRevocationOrDenial() throws Exception {
        Context context=ApplicationProvider.getApplicationContext();
        AgentAppLaunch denied=AgentAppLaunch.prepare(context,"com.android.settings");
        denied.decline();
        assertEquals("declined",denied.result());
        assertFalse(denied.matches(denied.id()));
        AgentAppLaunch revoked=AgentAppLaunch.prepare(context,"com.android.settings");
        try (ActivityScenario<MainActivity> scenario=ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity->assertFalse(revoked.approve(activity,revoked.id(),() -> false)));
            revoked.decline();
            assertEquals("declined",revoked.result());
        }
    }
}

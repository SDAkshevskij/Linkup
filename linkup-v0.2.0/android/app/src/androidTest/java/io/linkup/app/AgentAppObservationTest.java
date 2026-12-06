package io.linkup.app;

import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.phoneuse.service.LinkUpAccessibilityService;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AgentAppObservationTest {
    @Test public void advertisesScreenServiceOnlyWhereWindowProtectionIsAvailable() throws Exception {
        Context context=ApplicationProvider.getApplicationContext();
        var service=new ComponentName(context,LinkUpAccessibilityService.class);
        var info=context.getPackageManager().getServiceInfo(service,PackageManager.MATCH_DISABLED_COMPONENTS);
        assertEquals(Build.VERSION.SDK_INT>=34,info.enabled);
        if (Build.VERSION.SDK_INT<34) assertFalse(LinkUpAccessibilityService.available());
    }

    @Test public void restrictsARealObservationToTheApprovedUnlockedNonSecureWindow() throws Exception {
        Assume.assumeTrue(Build.VERSION.SDK_INT>=34 && Build.PRODUCT.startsWith("sdk"));
        var instrumentation=InstrumentationRegistry.getInstrumentation();
        var automation=instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        Context context=ApplicationProvider.getApplicationContext();
        String oldServices=shell(automation,"settings get secure enabled_accessibility_services");
        String oldEnabled=shell(automation,"settings get secure accessibility_enabled");
        assertTrue(oldServices.matches("[0-9A-Za-z._:/]*") && oldEnabled.matches("null|[01]"));
        String service=context.getPackageName()+"/com.phoneuse.service.LinkUpAccessibilityService";
        try {
            shell(automation,"settings put secure enabled_accessibility_services "+service);
            shell(automation,"settings put secure accessibility_enabled 1");
            long deadline=SystemClock.elapsedRealtime()+8000;
            while (!LinkUpAccessibilityService.available() && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(120);
            assertTrue("Accessibility service must be bound by Android",LinkUpAccessibilityService.available());
            var fixture=instrumentation.getContext();
            Intent show=new Intent(fixture,EmbeddableFixtureActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            var consent=new AtomicBoolean(true);
            try (ActivityScenario<MainActivity> ignored=ActivityScenario.launch(MainActivity.class)) {
                context.startActivity(show);
                awaitText(automation,"Synthetic LinkUp screen fixture");
                try (var session=screen(fixture.getPackageName(),consent)) {
                    String observation=session.observe();
                    assertTrue(observation,observation.contains("Synthetic LinkUp screen fixture"));
                    session.verifyDisclosure();
                    var button=awaitText(automation,"Open fixture dialog");
                    assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    awaitText(automation,"Different synthetic window");
                    assertThrows(IllegalStateException.class,session::verifyDisclosure);
                    assertThrows(IllegalStateException.class,session::observe);
                    shell(automation,"input keyevent KEYCODE_BACK");
                    consent.set(false);
                    assertThrows(IllegalStateException.class,session::observe);
                }
                consent.set(true);
                try (var unrelated=screen("io.linkup.unapproved",consent)) {
                    assertThrows(IllegalStateException.class,unrelated::observe);
                }
                shell(automation,"input keyevent KEYCODE_BACK");
                context.startActivity(new Intent(show).putExtra("secure",true));
                awaitText(automation,"Synthetic protected screen fixture");
                try (var secured=screen(fixture.getPackageName(),consent)) {
                    assertEquals("Android withheld the approved window",assertThrows(IllegalStateException.class,secured::observe).getMessage());
                }
                shell(automation,"input keyevent KEYCODE_BACK");
            }
        } finally {
            restore(automation,"enabled_accessibility_services",oldServices);
            restore(automation,"accessibility_enabled",oldEnabled);
        }
    }

    private static LinkUpAccessibilityService.AppScreenSession screen(String packageName,AtomicBoolean consent) {
        var instrumentation=InstrumentationRegistry.getInstrumentation();
        var session=new AtomicReference<LinkUpAccessibilityService.AppScreenSession>();
        instrumentation.runOnMainSync(()->session.set(LinkUpAccessibilityService.begin(packageName,consent::get,()->{})));
        assertNotNull("A visible screen-reading session must be installed by Android",session.get());
        return session.get();
    }

    private static void restore(UiAutomation automation,String key,String value) throws Exception {
        shell(automation,"null".equals(value) ? "settings delete secure "+key : "settings put secure "+key+" "+value);
    }

    private static AccessibilityNodeInfo awaitText(UiAutomation automation,String expected) {
        long deadline=SystemClock.elapsedRealtime()+12_000;
        while (SystemClock.elapsedRealtime()<deadline) {
            var node=automation.getRootInActiveWindow();
            if (node!=null) {
                for (var candidate:node.findAccessibilityNodeInfosByText(expected)) {
                    if (candidate.getText()!=null && expected.contentEquals(candidate.getText())) return candidate;
                }
            }
            SystemClock.sleep(120);
        }
        throw new AssertionError("The synthetic foreground did not show: "+expected);
    }

    private static String shell(UiAutomation automation,String command) throws Exception {
        try (var input=new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))) {
            return new String(input.readAllBytes(),StandardCharsets.UTF_8).trim();
        }
    }
}

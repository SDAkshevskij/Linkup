package io.linkup.app;

import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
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
        var automationInfo=automation.getServiceInfo();
        int automationFlags=automationInfo.flags;
        automationInfo.flags|=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        automation.setServiceInfo(automationInfo);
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
                try (var session=screen(fixture.getPackageName(),consent)) {
                    Rect overlayBounds=bounds(awaitOverlayText(automation,"Остановить агента"));
                    context.startActivity(new Intent(show).putExtra("stop_bounds",overlayBounds));
                    awaitText(automation,"Synthetic LinkUp screen fixture");
                    Rect markerBounds=bounds(awaitText(automation,"Overlay marker"));
                    Rect partialBounds=bounds(awaitText(automation,"Partial marker"));
                    overlayBounds=bounds(awaitOverlayText(automation,"Остановить агента"));
                    assertTrue("Stop control "+overlayBounds+" covers "+markerBounds,overlayBounds.contains(markerBounds));
                    assertTrue("Stop control "+overlayBounds+" partly covers "+partialBounds,
                            Rect.intersects(overlayBounds,partialBounds)
                            && !overlayBounds.contains(partialBounds));
                    String observation=session.observe();
                    assertTrue(observation,observation.contains("Synthetic LinkUp screen fixture"));
                    assertFalse("Labels under the Android Accessibility overlay are withheld",observation.contains("Overlay marker"));
                    assertFalse("Partly covered labels are withheld too",observation.contains("Partial marker"));
                    session.verifyDisclosure();
                    var target=target(observation,"Toggle fixture flag");
                    assertEquals("stale",session.click("stale",target.element));
                    var changedTarget=CompletableFuture.supplyAsync(()->session.click(target.snapshot,target.element));
                    var oldApproval=awaitOverlayText(automation,"Подтвердить нажатие");
                    assertTrue(awaitText(automation,"Rename fixture control").performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    awaitText(automation,"Renamed fixture control");
                    assertTrue(oldApproval.performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    assertEquals("stale",changedTarget.get(20,TimeUnit.SECONDS));
                    awaitText(automation,"Synthetic LinkUp screen fixture");

                    var declinedTarget=target(session.observe(),"Renamed fixture control");
                    var decline=CompletableFuture.supplyAsync(()->session.click(declinedTarget.snapshot,declinedTarget.element));
                    assertTrue(awaitOverlayText(automation,"Пропустить").performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    assertEquals("declined",decline.get(20,TimeUnit.SECONDS));
                    awaitText(automation,"Synthetic LinkUp screen fixture");

                    var confirmedTarget=target(session.observe(),"Renamed fixture control");
                    var request=CompletableFuture.supplyAsync(()->session.click(confirmedTarget.snapshot,confirmedTarget.element));
                    var approve=awaitOverlayText(automation,"Подтвердить нажатие");
                    awaitText(automation,"Synthetic LinkUp screen fixture");
                    MobileScreenshotTest.capture(automation,"agent-screen-action-approval",AgentAppObservationTest::showsApprovalCard);
                    assertTrue(approve.performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    assertEquals("changed",request.get(20,TimeUnit.SECONDS));
                    awaitText(automation,"Synthetic state enabled");
                    MobileScreenshotTest.capture(automation,"agent-screen-action-result",image->!showsApprovalCard(image));
                    assertEquals("stale",session.click(confirmedTarget.snapshot,confirmedTarget.element));
                    var editable=target(session.observe(),"Fixture note");
                    var fill=CompletableFuture.supplyAsync(()->session.enterText(editable.snapshot,editable.element,"Синтетическая заметка"));
                    var confirmText=awaitOverlayText(automation,"Ввести текст");
                    awaitOverlayText(automation,"Синтетическая заметка");
                    var emptyField=findEditableByHint(automation.getRootInActiveWindow(),"Fixture note");
                    assertNotNull("The actual editor is still present",emptyField);
                    assertTrue("The editor is empty until approval",emptyField.isShowingHintText() ||
                            emptyField.getText()==null || emptyField.getText().length()==0);
                    MobileScreenshotTest.capture(automation,"agent-screen-text-approval",AgentAppObservationTest::showsApprovalCard);
                    assertTrue(confirmText.performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    assertEquals("entered",fill.get(20,TimeUnit.SECONDS));
                    awaitText(automation,"Синтетическая заметка");
                    var refreshed=session.observe();
                    assertFalse(refreshed.contains("Синтетическая заметка"));
                    var sameField=target(refreshed,"Fixture note");
                    assertEquals("unavailable",session.enterText(sameField.snapshot,sameField.element,"Do not replace"));
                    awaitText(automation,"Синтетическая заметка");
                    var button=awaitText(automation,"Open fixture dialog");
                    assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    awaitText(automation,"Different synthetic window");
                    assertThrows(IllegalStateException.class,session::verifyDisclosure);
                    assertThrows(IllegalStateException.class,session::observe);
                    shell(automation,"input keyevent KEYCODE_BACK");
                    awaitText(automation,"Open fixture dialog");

                    var declinedDialogTarget=target(session.observe(),"Open fixture dialog");
                    var declinedDialog=CompletableFuture.supplyAsync(
                            ()->session.click(declinedDialogTarget.snapshot,declinedDialogTarget.element));
                    assertTrue(awaitOverlayText(automation,"Подтвердить нажатие")
                            .performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    awaitText(automation,"Different synthetic window");
                    awaitOverlayText(automation,"Разрешить просмотр");
                    assertTrue(awaitOverlayText(automation,"Пропустить").performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    assertEquals("window_declined",declinedDialog.get(20,TimeUnit.SECONDS));
                    assertThrows(IllegalStateException.class,session::verifyDisclosure);
                    assertThrows(IllegalStateException.class,session::observe);
                    shell(automation,"input keyevent KEYCODE_BACK");
                    awaitText(automation,"Open fixture dialog");

                    var dialogTarget=target(session.observe(),"Open fixture dialog");
                    var openDialog=CompletableFuture.supplyAsync(()->session.click(dialogTarget.snapshot,dialogTarget.element));
                    assertTrue(awaitOverlayText(automation,"Подтвердить нажатие")
                            .performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    awaitText(automation,"Different synthetic window");
                    var approveWindow=awaitOverlayText(automation,"Разрешить просмотр");
                    MobileScreenshotTest.capture(automation,"agent-screen-window-approval",AgentAppObservationTest::showsApprovalCard);
                    assertTrue(approveWindow.performAction(AccessibilityNodeInfo.ACTION_CLICK));
                    assertEquals("window_approved",openDialog.get(20,TimeUnit.SECONDS));
                    assertEquals("stale",session.click(dialogTarget.snapshot,dialogTarget.element));
                    session.verifyDisclosure();
                    assertTrue(session.observe().contains("Different synthetic window"));
                    shell(automation,"input keyevent KEYCODE_BACK");
                    awaitText(automation,"Open fixture dialog");
                    consent.set(false);
                    assertThrows(IllegalStateException.class,session::observe);
                }
                consent.set(true);
                try (var unrelated=screen("io.linkup.unapproved",consent)) {
                    assertThrows(IllegalStateException.class,unrelated::observe);
                }
                context.startActivity(new Intent(show).addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK).putExtra("secure",true));
                awaitText(automation,"Synthetic protected screen fixture");
                try (var secured=screen(fixture.getPackageName(),consent)) {
                    assertEquals("Android withheld the approved window",assertThrows(IllegalStateException.class,secured::observe).getMessage());
                }
                shell(automation,"input keyevent KEYCODE_BACK");
                awaitText(automation,"Synthetic state enabled");
                shell(automation,"input keyevent KEYCODE_BACK");
            }
        } finally {
            String fixture=new ComponentName(instrumentation.getContext(),EmbeddableFixtureActivity.class).flattenToString();
            shell(automation,"am start -W -f 0x10008000 -n "+fixture+" --ez finish_fixture true");
            restore(automation,"enabled_accessibility_services",oldServices);
            restore(automation,"accessibility_enabled",oldEnabled);
            automationInfo.flags=automationFlags;
            automation.setServiceInfo(automationInfo);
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

    private static Rect bounds(AccessibilityNodeInfo node) {
        Rect bounds=new Rect();
        node.getBoundsInScreen(bounds);
        return bounds;
    }

    private record Target(String snapshot,int element) { }

    private static boolean showsApprovalCard(Bitmap image) {
        for (int y=0;y<image.getHeight()/2;y+=8) {
            for (int x=image.getWidth()/2;x<image.getWidth();x+=8) {
                if (image.getPixel(x,y)==0xff1a2417) return true;
            }
        }
        return false;
    }

    private static Target target(String observation,String label) {
        var target=Pattern.compile("(?m)^\\[(\\d+)\\] .*\""+Pattern.quote(label)+"\"").matcher(observation);
        assertTrue("The donor snapshot must include the fixture control",target.find());
        var version=Pattern.compile("(?m)^snapshot ([0-9a-f-]+)$").matcher(observation);
        assertTrue(version.find());
        return new Target(version.group(1),Integer.parseInt(target.group(1)));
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

    private static AccessibilityNodeInfo findEditableByHint(AccessibilityNodeInfo node,String hint) {
        if (node==null) return null;
        if (node.isEditable() && node.getHintText()!=null && hint.contentEquals(node.getHintText())) return node;
        for (int i=0;i<node.getChildCount();i++) {
            var found=findEditableByHint(node.getChild(i),hint);
            if (found!=null) return found;
        }
        return null;
    }

    private static AccessibilityNodeInfo awaitOverlayText(UiAutomation automation,String expected) {
        long deadline=SystemClock.elapsedRealtime()+12_000;
        while (SystemClock.elapsedRealtime()<deadline) {
            for (var window:automation.getWindows()) {
                if (window.getType()!=android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
                var root=window.getRoot();
                if (root==null) continue;
                for (var candidate:root.findAccessibilityNodeInfosByText(expected)) {
                    if (candidate.getText()!=null && expected.contentEquals(candidate.getText())) return candidate;
                }
            }
            SystemClock.sleep(120);
        }
        throw new AssertionError("Missing LinkUp approval overlay");
    }

    private static String shell(UiAutomation automation,String command) throws Exception {
        try (var input=new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))) {
            return new String(input.readAllBytes(),StandardCharsets.UTF_8).trim();
        }
    }
}

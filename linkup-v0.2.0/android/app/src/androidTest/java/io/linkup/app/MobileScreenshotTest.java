package io.linkup.app;

import android.app.UiAutomation;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.webkit.WebView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import static io.linkup.app.WebViewProbe.js;
import static io.linkup.app.WebViewProbe.waitTrue;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class MobileScreenshotTest {
    @Test public void capturesSettingsInBothOrientations() throws Exception {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            for (boolean landscape : new boolean[]{false,true}) {
                scenario.onActivity(activity -> activity.setRequestedOrientation(landscape
                        ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
                waitTrue(scenario, (landscape ? "innerWidth > innerHeight" : "innerWidth < innerHeight")
                        + " && typeof window.linkupImportShare==='function'");
                js(scenario, "(()=>{const d=document.querySelector('#settingsDialog');"
                        + "if(!d.open)document.querySelector('#mobileSettings').click();d.scrollTop=0;return true})()");
                waitTrue(scenario, "document.querySelector('#settingsDialog').open");
                capture(scenario, landscape ? "landscape-settings" : "portrait-settings");
            }
        }
    }

    static void capture(ActivityScenario<MainActivity> scenario, String name) throws Exception {
        capture(scenario, name, bitmap -> true);
    }

    static void capture(ActivityScenario<MainActivity> scenario, String name,
                        Predicate<Bitmap> frameReady) throws Exception {
        js(scenario, "window.linkupScreenshotFrame=false;"
                + "requestAnimationFrame(()=>requestAnimationFrame(()=>window.linkupScreenshotFrame=true));true");
        waitTrue(scenario, "window.linkupScreenshotFrame===true");
        CountDownLatch drawn = new CountDownLatch(1);
        scenario.onActivity(activity -> activity.web.postVisualStateCallback(0, new WebView.VisualStateCallback() {
            @Override public void onComplete(long requestId) {
                activity.web.invalidate();
                activity.web.postOnAnimation(() -> activity.web.postOnAnimation(drawn::countDown));
            }
        }));
        assertTrue("WebView drew the screenshot frame", drawn.await(10, TimeUnit.SECONDS));
        UiAutomation automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        capture(automation,name,frameReady);
    }

    static void capture(UiAutomation automation, String name, Predicate<Bitmap> frameReady) throws Exception {
        automation.waitForIdle(500, 5000);
        Bitmap shot = null;
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        do {
            Bitmap frame=automation.takeScreenshot();
            if (frame != null) {
                if (frameReady.test(frame)) {
                    shot=frame;
                    break;
                }
                frame.recycle();
            }
            Thread.sleep(150);
        } while (System.nanoTime()<deadline);
        assertNotNull("screen capture contains the rendered layout", shot);
        writeScreenshot(automation,shot,name);
    }

    private static void writeScreenshot(UiAutomation automation, Bitmap shot, String name) throws Exception {
        assertNotNull("screen capture contains the rendered layout",shot);
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                // Gradle uninstalls the tested app, including its external files.
                ParcelFileDescriptor[] pipes = automation.executeShellCommandRw(
                        "dd of=/data/local/tmp/linkup-mobile-" + name + ".png");
                try (var result = new ParcelFileDescriptor.AutoCloseInputStream(pipes[0])) {
                    try (var output = new ParcelFileDescriptor.AutoCloseOutputStream(pipes[1])) {
                        assertTrue(shot.compress(Bitmap.CompressFormat.PNG, 100, output));
                    }
                    assertTrue("screenshot writer finished", result.read() == -1);
                }
            } else {
                File directory = InstrumentationRegistry.getInstrumentation().getTargetContext()
                        .getExternalFilesDir("mobile-screenshots");
                assertNotNull(directory);
                try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
                    assertTrue(shot.compress(Bitmap.CompressFormat.PNG, 100, output));
                }
            }
        } finally {
            shot.recycle();
        }
    }
}

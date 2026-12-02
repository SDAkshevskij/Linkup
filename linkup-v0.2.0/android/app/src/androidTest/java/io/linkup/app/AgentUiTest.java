package io.linkup.app;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.ImageReader;
import android.provider.Settings;
import android.view.Display;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;

import static io.linkup.app.WebViewProbe.js;
import static io.linkup.app.WebViewProbe.waitTrue;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AgentUiTest {
    @Test public void showsSignedOutAgentAndKeepsTaskUnavailableAcrossRotation() throws Exception {
        try (ActivityScenario<MainActivity> scenario=ActivityScenario.launch(MainActivity.class)) {
            waitTrue(scenario,"!document.querySelector('#agentOpen').hidden");
            js(scenario,"document.querySelector('#agentOpen').click();true");
            waitTrue(scenario,"document.querySelector('#agentRoom').open && document.querySelector('#agentRun').disabled"
                    +" && document.querySelector('#agentConnect').textContent==='Continue with ChatGPT'");
            MobileScreenshotTest.capture(scenario,"agent-portrait");
            scenario.onActivity(a->a.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            waitTrue(scenario,"innerWidth>innerHeight && document.querySelector('#agentRoom').open"
                    +" && document.querySelector('#agentRun').disabled");
            MobileScreenshotTest.capture(scenario,"agent-landscape");
        }
    }

    @Test public void checksAndroidLaunchPolicyForUnprivilegedPrivateVirtualDisplay() {
        Context context=ApplicationProvider.getApplicationContext();
        DisplayManager manager=context.getSystemService(DisplayManager.class);
        ActivityManager activities=context.getSystemService(ActivityManager.class);
        try (ImageReader sink=ImageReader.newInstance(320,240,PixelFormat.RGBA_8888,2)) {
            VirtualDisplay display=manager.createVirtualDisplay("LinkUp CI private display",320,240,160,
                    sink.getSurface(),DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
            assertNotNull("ordinary APK can create a private display",display);
            try {
                int id=display.getDisplay().getDisplayId();
                assertNotEquals(Display.DEFAULT_DISPLAY,id);
                Intent own=new Intent(context,MainActivity.class);
                Intent other=new Intent(Settings.ACTION_SETTINGS);
                assertTrue(activities.isActivityStartAllowedOnDisplay(context, id, own));
                assertTrue(activities.isActivityStartAllowedOnDisplay(context, Display.DEFAULT_DISPLAY, other));
                assertFalse("another UID cannot launch Settings on this app's private display",
                        activities.isActivityStartAllowedOnDisplay(context, id, other));
            } finally { display.release(); }
        }
    }
}

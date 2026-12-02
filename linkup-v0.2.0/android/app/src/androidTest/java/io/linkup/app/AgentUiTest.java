package io.linkup.app;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.ImageReader;
import android.provider.Settings;
import android.view.Display;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.json.JSONArray;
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
            int portraitWidth=Integer.parseInt(js(scenario,"innerWidth"));
            MobileScreenshotTest.capture(scenario,"agent-portrait");
            scenario.onActivity(a->a.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            try {
                waitTrue(scenario,"innerWidth>innerHeight && innerWidth>"+portraitWidth
                        +" && document.querySelector('#agentRoom').open && document.querySelector('#agentRun').disabled"
                        +" && (()=>{const r=document.querySelector('#agentRoom').getBoundingClientRect();"
                        +"const run=document.querySelector('#agentRun').getBoundingClientRect();"
                        +"const connect=document.querySelector('#agentConnect').getBoundingClientRect();"
                        +"return Math.abs(r.left+r.right-innerWidth)<4 && r.bottom<=innerHeight+1"
                        +" && (innerWidth<500 || innerHeight>460 || (run.bottom<=r.bottom+1"
                        +" && connect.bottom<=r.bottom+1))})()");
            } catch (AssertionError failure) {
                String geometry=js(scenario,"""
                        [innerWidth,innerHeight,...['#agentRoom','.agent-layout','#agentRun','#agentPrompt','#agentConnect']
                            .map(selector=>document.querySelector(selector).getBoundingClientRect().toJSON())]
                        """);
                throw new AssertionError("Landscape Agent geometry: "+geometry,failure);
            }
            JSONArray header=new JSONArray(js(scenario,"""
                    (()=>{const dialog=document.querySelector('#agentRoom');
                    const r=dialog.querySelector('.agent-heading').getBoundingClientRect();
                    const rgb=getComputedStyle(dialog).backgroundColor.match(/[0-9]+/g);
                    return [innerWidth,r.left+r.width*.73,r.top+r.height*.5,...rgb]})()
                    """));
            int[] origin=new int[2];
            int[] width=new int[1];
            scenario.onActivity(activity -> {
                activity.web.getLocationOnScreen(origin);
                width[0]=activity.web.getWidth();
            });
            double scale=width[0]/header.getDouble(0);
            int x=origin[0]+(int)Math.round(header.getDouble(1)*scale);
            int y=origin[1]+(int)Math.round(header.getDouble(2)*scale);
            int red=header.getInt(3), green=header.getInt(4), blue=header.getInt(5);
            MobileScreenshotTest.capture(scenario,"agent-landscape", frame -> {
                if (x<0 || y<0 || x>=frame.getWidth() || y>=frame.getHeight()) return false;
                Bitmap readable=frame.getConfig()==Bitmap.Config.HARDWARE
                        ? frame.copy(Bitmap.Config.ARGB_8888,false) : frame;
                int pixel;
                try { pixel=readable.getPixel(x,y); }
                finally { if (readable!=frame) readable.recycle(); }
                return Math.abs(Color.red(pixel)-red)<=4 && Math.abs(Color.green(pixel)-green)<=4
                        && Math.abs(Color.blue(pixel)-blue)<=4;
            });
        }
    }

    @Test public void rendersWorkflowDraftAsStepsAndKeepsArgumentsAsText() throws Exception {
        try (ActivityScenario<MainActivity> scenario=ActivityScenario.launch(MainActivity.class)) {
            waitTrue(scenario,"!document.querySelector('#agentOpen').hidden");
            try {
                js(scenario,"""
                        window.linkupFixtureNative=window.LinkUpNative;
                        window.LinkUpNative={call(action,args){
                            if(action!=='agentState')return window.linkupFixtureNative.call(action,args);
                            const draft=JSON.stringify({steps:[
                                {type:'launch_app',params:{package:'io.linkup.fixture'}},
                                {type:'find_and_click',params:{text:'<b>Пример</b>'}},
                                {type:'wait',params:{ms:'1200'}}
                            ],schedule:{}});
                            return JSON.stringify({value:{phase:'completed',task:{draft}}});
                        }};
                        document.querySelector('#agentOpen').click();true
                        """);
                waitTrue(scenario,"!document.querySelector('#agentDraft').hidden"
                        +" && document.querySelectorAll('#agentDraftSteps li').length===3");
                js(scenario,"document.querySelector('#agentDraft').open=true;true");
                waitTrue(scenario,"document.querySelector('#agentDraftSteps').textContent.includes('<b>Пример</b>')"
                        +" && !document.querySelector('#agentDraftSteps b')");
                MobileScreenshotTest.capture(scenario,"agent-workflow");
            } finally {
                js(scenario,"window.LinkUpNative=window.linkupFixtureNative;delete window.linkupFixtureNative;true");
            }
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
                assertTrue(activities.isActivityStartAllowedOnDisplay(context, Display.DEFAULT_DISPLAY, own));
                assertTrue(activities.isActivityStartAllowedOnDisplay(context, Display.DEFAULT_DISPLAY, other));
                // AOSP checks whether the activity allows embedding on an untrusted display
                // before it considers ownership of a private display.
                assertFalse("LinkUp's normal activity does not allow embedding",
                        activities.isActivityStartAllowedOnDisplay(context, id, own));
                assertFalse("Settings must stay off the untrusted display",
                        activities.isActivityStartAllowedOnDisplay(context, id, other));
            } finally { display.release(); }
        }
    }
}

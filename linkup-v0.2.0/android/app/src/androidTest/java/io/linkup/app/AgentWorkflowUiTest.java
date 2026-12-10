package io.linkup.app;

import android.content.Context;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import org.junit.Test;
import org.junit.runner.RunWith;

import static io.linkup.app.WebViewProbe.js;
import static io.linkup.app.WebViewProbe.waitTrue;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AgentWorkflowUiTest {
    @Test public void savesApprovesAndRunsWithoutChatGptOrNetwork() throws Exception {
        Context context=ApplicationProvider.getApplicationContext();
        try (EmulatorNetwork offline=EmulatorNetwork.disconnect(context);
             ActivityScenario<MainActivity> scenario=ActivityScenario.launch(MainActivity.class)) {
            offline.assertDisconnected();
            waitTrue(scenario,"!document.querySelector('#agentOpen').hidden");
            js(scenario,"document.querySelector('#agentOpen').click();true");
            waitTrue(scenario,"document.querySelector('#agentConnect').textContent==='Continue with ChatGPT'"
                    +" && document.querySelector('#agentRun').disabled");
            js(scenario,"document.querySelector('#agentWorkflowLibrary').open=true;true");
            waitTrue(scenario,"!document.querySelector('#agentWorkflowNew').disabled");
            js(scenario,"""
                    document.querySelector('#agentWorkflowNew').click();
                    document.querySelector('#agentWorkflowName').value='Локальные часы';
                    document.querySelector('#agentWorkflowEditor').requestSubmit();true
                    """);
            waitTrue(scenario,"document.querySelector('#agentWorkflowPrimary').textContent==='Одобрить эту версию'");
            js(scenario,"document.querySelector('#agentWorkflowPrimary').click();true");
            waitTrue(scenario,"document.querySelector('#agentWorkflowPrimary').textContent==='Запустить локально'");
            js(scenario,"document.querySelector('#agentWorkflowReview').scrollIntoView({block:'end'});true");
            MobileScreenshotTest.capture(scenario,"agent-saved-workflow");
            var before=ZonedDateTime.now().truncatedTo(ChronoUnit.MINUTES);
            js(scenario,"document.querySelector('#agentWorkflowPrimary').click();true");
            waitTrue(scenario,"document.querySelector('#agentStatus').textContent==='Сценарий выполнен'"
                    +" && !document.querySelector('#agentResult').hidden");
            var after=ZonedDateTime.now().truncatedTo(ChronoUnit.MINUTES);
            String result=new org.json.JSONArray("["+js(scenario,"document.querySelector('#agentResult').textContent")+"]").getString(0);
            assertTrue(result.contains(before.toOffsetDateTime().toString().replace("T","  "))
                    || result.contains(after.toOffsetDateTime().toString().replace("T","  ")));
            offline.assertDisconnected();
            waitTrue(scenario,"document.querySelector('#agentWorkflowLastRun').textContent.includes(' · ')");
            js(scenario,"document.querySelector('#agentWorkflowDelete').click();document.querySelector('#agentWorkflowDelete').click();true");
            waitTrue(scenario,"!document.querySelector('#agentWorkflowEntries li')");
        }
    }
}

package io.linkup.app.agent;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import io.linkup.engine.ProfileMemory;
import java.io.File;
import java.util.UUID;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ProfileMemoryTest {
    @Test public void rejectsStaleProfileActionsAfterAccountSwitch() throws Exception {
        Context context=ApplicationProvider.getApplicationContext();
        File credentials=File.createTempFile("agent-memory-test",null,context.getCacheDir());
        String first="oaiapp_fixture_"+UUID.randomUUID();
        String second="oaiapp_fixture_"+UUID.randomUUID();
        AgentVault vault=new AgentVault(credentials);
        vault.write(new JSONObject().put("host","urn:uuid:"+UUID.randomUUID()).put("active",first)
                .put("profiles",new JSONObject()
                        .put(first,new JSONObject().put("client",first))
                        .put(second,new JSONObject().put("client",second))));
        try (AgentAccounts accounts=new AgentAccounts(context,vault)) {
            long firstId=awaitMemory(accounts,first,"agentMemorySave","Локальная заметка")
                    .getJSONArray("entries").getJSONObject(0).getLong("id");
            accounts.select(second);
            assertEquals(0,awaitMemory(accounts,second,"agentMemory","").getJSONArray("entries").length());
            assertThrows(Exception.class,()->accounts.memory(first,"agentMemoryDelete",firstId,""));
            accounts.select(first);
            assertEquals(1,awaitMemory(accounts,first,"agentMemory","").getJSONArray("entries").length());
            accounts.memory(first,"agentMemoryDelete",firstId,"");
        } finally {
            assertTrue(credentials.delete());
        }
    }

    private JSONObject awaitMemory(AgentAccounts accounts,String profile,String action,String text) throws Exception {
        long deadline=android.os.SystemClock.elapsedRealtime()+5000;
        while (android.os.SystemClock.elapsedRealtime()<deadline) {
            if (accounts.state().optString("active").equals(profile)) {
                try { return accounts.memory(profile,action,0,text); }
                catch (Exception pending) {
                    if (!"Вернитесь к текущему аккаунту и снова откройте память.".equals(pending.getMessage())) throw pending;
                }
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Profile did not become active");
    }

    @Test public void isolatesProfilesAndPersistsEditsAcrossReopen() throws Exception {
        Context context=ApplicationProvider.getApplicationContext();
        String first="oaiapp_fixture_"+UUID.randomUUID();
        String second="oaiapp_fixture_"+UUID.randomUUID();
        long id;
        try (ProfileMemory memory=new ProfileMemory(context,first)) {
            memory.add("Предпочитаю тёмную тему");
            memory.add("  Предпочитаю   тёмную тему  ");
            var rows=memory.list();
            assertEquals(1,rows.length());
            id=rows.getJSONObject(0).getLong("id");
            assertThrows(IllegalArgumentException.class,()->memory.add("password: FixtureOnly123"));
        }
        try (ProfileMemory unrelated=new ProfileMemory(context,second)) {
            assertEquals(0,unrelated.list().length());
            assertFalse(unrelated.delete(id));
        }
        try (ProfileMemory restored=new ProfileMemory(context,first)) {
            JSONObject row=restored.list().getJSONObject(0);
            assertEquals(id,row.getLong("id"));
            assertTrue(restored.edit(id,"Предпочитаю тёмную тему вечером"));
        }
        try (ProfileMemory restored=new ProfileMemory(context,first)) {
            assertEquals("Предпочитаю тёмную тему вечером",restored.list().getJSONObject(0).getString("text"));
            assertTrue(restored.delete(id));
            assertEquals(0,restored.list().length());
        }
    }
}

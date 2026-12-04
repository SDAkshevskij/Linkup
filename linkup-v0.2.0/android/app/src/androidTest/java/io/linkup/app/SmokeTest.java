package io.linkup.app;

import android.content.Context;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.OutputStream;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.json.JSONObject;
import static org.junit.Assert.assertEquals;
import static io.linkup.app.WebViewProbe.js;
import static io.linkup.app.WebViewProbe.waitTrue;

@RunWith(AndroidJUnit4.class)
public class SmokeTest {
    @Test public void opensLocalUiAndActivityScreen() throws Exception {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            waitTrue(scenario, "document.readyState === 'complete' && !!document.querySelector('#composer') && typeof window.linkupImportShare === 'function'");
            waitTrue(scenario, "(()=>{try{const r=JSON.parse(LinkUpNative.call('status','{}'));return !r.error && typeof r.value==='object';}catch(e){return false;}})()");
            js(scenario, "document.querySelector('[data-page=activity]').click(); true");
            waitTrue(scenario, "!document.querySelector('#activityView').hidden && !!document.querySelector('#actTimeline')");
            waitTrue(scenario, "document.querySelector('#activityStatus').textContent.length > 0");
        }
    }
    @Test public void showsSettingsErrorsWithoutLeavingAndroidDialog() throws Exception {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            waitTrue(scenario, "typeof window.linkupImportShare==='function'");
            js(scenario, "document.querySelector('#mobileSettings').click();"
                    + "document.querySelector('#sbUrl').value='invalid-url';document.querySelector('#saveCloud').click();true");
            waitTrue(scenario, "document.querySelector('#settingsDialog').open && "
                    + "document.querySelector('#supabaseStatus').textContent.includes('HTTPS')");
            js(scenario, "document.querySelector('#driveConnect').click();true");
            waitTrue(scenario, "document.querySelector('#diskStatus').textContent.includes('Supabase')");
        }
    }
    @Test public void importsSharedText() throws Exception {
        Context c = ApplicationProvider.getApplicationContext();
        Intent i = new Intent(c, MainActivity.class).setAction(Intent.ACTION_SEND).setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, "LinkUp CI share test");
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(i)) {
            waitTrue(scenario, "!!document.querySelector('#message') && document.querySelector('#message').value.includes('LinkUp CI share test')");
            scenario.recreate();
            waitTrue(scenario, "document.querySelector('#message').value === 'LinkUp CI share test'");
        }
    }

    @Test public void queuesTwoSharedIntentsInOrderBeforeTheWebViewReadsThem() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        // Match ActivityScenario's launch route, but do not copy its task-clearing flags.
        Intent shareRoute = new Intent(context, MainActivity.class)
                .setAction(Intent.ACTION_SEND).setType("text/plain");
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(shareRoute)) {
            waitTrue(scenario, MobileUiTest.READY);
            js(scenario,"window.resumeShares=window.linkupImportShare;window.linkupImportShare=()=>{};true");
            scenario.onActivity(activity -> {
                for (String text : new String[]{"First synthetic share", "Second synthetic share"}) {
                    activity.startActivity(new Intent(activity.getIntent())
                            .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(Intent.EXTRA_TEXT,text));
                }
            });
            waitTrue(scenario,"JSON.parse(LinkUpNative.call('shareList','{}')).value.text==='First synthetic share'");
            js(scenario,"window.linkupImportShare=window.resumeShares;window.linkupImportShare();true");
            waitTrue(scenario,"document.querySelector('#message').value==='First synthetic share\\nSecond synthetic share'");
        }
    }

    @Test public void importsLargeSharedContentUriAndRevokesItsReadUrl() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        ContentValues metadata = new ContentValues();
        String name = "LinkUp-CI-Share-" + System.nanoTime() + ".bin";
        metadata.put(MediaStore.Downloads.DISPLAY_NAME, name);
        metadata.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
        Uri file = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, metadata);
        org.junit.Assert.assertNotNull(file);
        try {
            try (OutputStream output = context.getContentResolver().openOutputStream(file)) {
                byte[] block = new byte[64 * 1024];
                for (int i = 0; i < 192; i++) {
                    block[0] = (byte)i;
                    block[block.length - 1] = (byte)~i;
                    output.write(block);
                }
            }
            Intent route = new Intent(context, MainActivity.class)
                    .setAction(Intent.ACTION_SEND).setType("application/octet-stream");
            try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(route)) {
                waitTrue(scenario, MobileUiTest.READY);
                js(scenario, "window.shareReads=[];const get=window.fetch;"
                        + "window.fetch=(url,options)=>{if(String(url).includes('/share/'))shareReads.push(url);"
                        + "return get(url,options)};true");
                scenario.onActivity(activity -> activity.startActivity(new Intent(activity.getIntent())
                        .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        .putExtra(Intent.EXTRA_STREAM, file)));
                waitTrue(scenario, "document.querySelector('#staged').textContent.includes('" + name + "')");
                scenario.recreate();
                js(scenario, "document.querySelector('#send').click();true");
                waitTrue(scenario, "document.querySelector('#history').textContent.includes('" + name + "')");
                js(scenario, """
                    (() => {
                      const opening=indexedDB.open('linkup-v1',1);
                      opening.onsuccess=()=>{
                        const db=opening.result;
                        const tx=db.transaction(['items','blobs'],'readonly');
                        const items=tx.objectStore('items').getAll();
                        items.onsuccess=()=>{
                          const item=items.result.find(x=>x.file_name==='%s');
                          const data=tx.objectStore('blobs').get(item.key);
                          data.onsuccess=async()=>{
                            const blob=data.result.blob;
                            const sample=new Uint8Array(await blob.slice(-65536).arrayBuffer());
                            const count=window.shareReads.length;
                            const stale=await fetch(window.shareReads[0]).then(r=>r.status,()=>-1);
                            window.shareEvidence={count,size:blob.size,start:sample[0],end:sample[65535],stale};
                            db.close();
                          };
                        };
                      };
                      return true;
                    })()
                    """.formatted(name));
                waitTrue(scenario, "Boolean(window.shareEvidence)");
                JSONObject evidence=new JSONObject(js(scenario,"window.shareEvidence"));
                assertEquals("stream requests",1,evidence.getInt("count"));
                assertEquals("stored file size",12582912,evidence.getInt("size"));
                assertEquals("last block first byte",191,evidence.getInt("start"));
                assertEquals("last block last byte",64,evidence.getInt("end"));
                assertEquals("stale capability",404,evidence.getInt("stale"));
            }
        } finally {
            context.getContentResolver().delete(file, null, null);
        }
    }
}

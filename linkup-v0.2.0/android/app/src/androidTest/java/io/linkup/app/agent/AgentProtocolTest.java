package io.linkup.app.agent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.core.app.ApplicationProvider;
import android.content.Context;
import android.os.BatteryManager;
import io.linkup.engine.DonorRun;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AgentProtocolTest {
    private static final long NOW = 1796000000;
    private static final String CLIENT = "oaiapp_synthetic";

    @Test public void verifiesSignedIdentityAndRejectsOtherAccountContext() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        RSAPublicKey key = (RSAPublicKey) pair.getPublic();
        JSONObject jwk = new JSONObject().put("kid","fixture").put("kty","RSA").put("alg","RS256").put("use","sig")
                .put("n",encode(key.getModulus().toByteArray())).put("e",encode(key.getPublicExponent().toByteArray()));
        JSONObject jwks = new JSONObject().put("keys",new JSONArray().put(jwk));
        JSONObject claims = new JSONObject().put("iss",ChatGptOAuth.ISSUER).put("sub","synthetic")
                .put("aud",CLIENT).put("iat",NOW-5).put("exp",NOW+60).put("nonce","fixture-nonce");
        String token = sign(pair,claims);
        assertEquals("synthetic",ChatGptIdentity.verify(token,jwks,CLIENT,"fixture-nonce",NOW).subject());
        assertThrows(IllegalArgumentException.class,()->ChatGptIdentity.verify(token,jwks,CLIENT,"wrong",NOW));
        assertThrows(IllegalArgumentException.class,()->ChatGptIdentity.verify(token,jwks,"other","fixture-nonce",NOW));
        assertThrows(IllegalArgumentException.class,()->ChatGptIdentity.verify(token,jwks,CLIENT,"fixture-nonce",NOW+120));
        String forged = sign(generator.generateKeyPair(),claims);
        assertThrows(IllegalArgumentException.class,()->ChatGptIdentity.verify(forged,jwks,CLIENT,"fixture-nonce",NOW));
        JSONObject ambiguous = new JSONObject().put("keys",new JSONArray().put(jwk).put(jwk));
        assertThrows(IllegalArgumentException.class,()->ChatGptIdentity.verify(token,ambiguous,CLIENT,"fixture-nonce",NOW));
    }

    @Test public void waitsForCompletedEventAndRejectsTruncationOrCancellation() throws Exception {
        String done = "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[]}}\r\n\r\n";
        String delta = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"fixture\"}\n\n";
        String incomplete = "data: {\"type\":\"response.incomplete\"}\n\n";
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        var active = new ChatGptHttp.Cancellation();
        assertEquals("completed",ChatGptResponses.completed(reader(delta+done),active,deadline).getString("status"));
        assertThrows(IOException.class,()->ChatGptResponses.completed(reader(delta),active,deadline));
        assertThrows(IOException.class,()->ChatGptResponses.completed(reader(incomplete+done),active,deadline));
        active.cancel();
        assertThrows(IOException.class,()->ChatGptResponses.completed(reader(done),active,deadline));
    }

    @Test public void storesCredentialBundleInKeystoreAndDetectsAlteredBytes() throws Exception {
        Context app=ApplicationProvider.getApplicationContext();
        File file=File.createTempFile("agent-vault-ci","",app.getCacheDir());
        try {
            AgentVault vault=new AgentVault(file);
            String canary="SYNTHETIC_ACCESS_TOKEN";
            vault.write(new JSONObject().put("access",canary));
            assertEquals(canary,vault.read().getString("access"));
            byte[] data=Files.readAllBytes(file.toPath());
            assertFalse(new String(data,StandardCharsets.ISO_8859_1).contains(canary));
            data[data.length-1]^=1;
            Files.write(file.toPath(),data);
            assertThrows(java.security.GeneralSecurityException.class,vault::read);
        } finally {
            assertTrue(file.delete());
        }
    }

    @Test public void retainsOnlyTheIssuedRegistrationWhenExchangeFails() throws Exception {
        Context app=ApplicationProvider.getApplicationContext();
        File file=new File(Files.createTempDirectory(app.getCacheDir().toPath(),"agent-registration-ci").toFile(),"accounts");
        try {
            String completeClient="oaiapp_existing_fixture";
            String host="urn:uuid:emulator-registration-fixture";
            AgentVault vault=new AgentVault(file);
            JSONObject initial=new JSONObject().put("host",host).put("active",completeClient)
                    .put("profiles",new JSONObject().put(completeClient,new JSONObject().put("client",completeClient)));
            vault.write(initial);
            var redirect=URI.create("http://127.0.0.1:49152/auth/callback");
            var attempt=ChatGptOAuth.start(redirect,host,null);
            var grant=attempt.callback("state="+attempt.state()+"&client_id="+CLIENT+"&code=synthetic_code_do_not_save");
            assertThrows(IOException.class,()->attempt.exchange(grant,
                    issued -> vault.write(vault.read().put("incompleteRegistration",issued)),
                    form -> {
                        assertEquals(form.get("client_id"),new AgentVault(file).read().getString("incompleteRegistration"));
                        throw new IOException("Synthetic network outage");
                    }));
            JSONObject restored=new AgentVault(file).read();
            assertEquals(completeClient,restored.getString("active"));
            assertEquals(1,restored.getJSONObject("profiles").length());
            assertFalse(restored.toString().contains(grant.code()));
            assertFalse(restored.toString().contains(attempt.verifier()));
            assertFalse(new String(Files.readAllBytes(file.toPath()),StandardCharsets.ISO_8859_1).contains(CLIENT));
            String saved=restored.getString("incompleteRegistration");
            var retry=ChatGptOAuth.start(redirect,restored.getString("host"),saved);
            assertTrue(retry.authorizationUri().toString().contains("client_id="+CLIENT));
            assertThrows(IllegalArgumentException.class,
                    ()->retry.callback("state="+retry.state()+"&client_id=oaiapp_other&code=synthetic"));
        } finally {
            assertTrue(file.delete());
            assertTrue(file.getParentFile().delete());
        }
    }

    @Test public void runsDonorToolAgainstAndroidBatteryWithoutFolderGrant() {
        Context app=ApplicationProvider.getApplicationContext();
        BatteryManager battery=app.getSystemService(BatteryManager.class);
        assertNotNull(battery);
        int percent=battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        assertTrue("Android emulator must report its battery",percent>=0 && percent<=100);
        var rounds=new java.util.concurrent.atomic.AtomicInteger();
        String answer=DonorRun.run(app,"fixture","Read battery status", request -> {
            try {
                var input=new JSONObject(request);
                var tools=input.getJSONArray("tools").getJSONObject(0).getJSONArray("tools");
                assertTrue(tools.toString().contains("\"battery_status\""));
                assertFalse(tools.toString().contains("\"find_files\""));
                if (rounds.getAndIncrement()==0) {
                    return """
                            {"status":"completed","output":[{"type":"function_call","namespace":"linkup",
                            "name":"battery_status","call_id":"emulator-battery","arguments":"{}"}]}
                            """;
                }
                var items=input.getJSONArray("input");
                var result=items.getJSONObject(items.length()-1);
                assertEquals("function_call_output",result.getString("type"));
                assertEquals("emulator-battery",result.getString("call_id"));
                String output=result.getString("output");
                assertTrue("Native battery result: "+output,output.contains("\"percent\":"+percent));
                return """
                        {"status":"completed","output":[{"type":"message","content":[
                        {"type":"output_text","text":"Battery observed"}]}]}
                        """;
            } catch (org.json.JSONException invalid) {
                throw new AssertionError(invalid);
            }
        }, description -> {}, null, draft -> fail("No workflow was requested"));
        assertEquals(2,rounds.get());
        assertEquals("Battery observed",answer);
    }

    @Test public void searchesRealLauncherActivitiesWithoutOpeningTheScreen() {
        Context app=ApplicationProvider.getApplicationContext();
        var rounds=new java.util.concurrent.atomic.AtomicInteger();
        String answer=DonorRun.run(app,"fixture","Find the LinkUp app",request -> {
            try {
                var input=new JSONObject(request);
                var tools=input.getJSONArray("tools").getJSONObject(0).getJSONArray("tools").toString();
                assertTrue(tools.contains("\"list_apps\""));
                assertFalse(tools.contains("\"open_app\"") || tools.contains("\"get_screen\""));
                if (rounds.incrementAndGet()==1) {
                    var call=new JSONObject().put("type","function_call").put("status","completed")
                            .put("name","list_apps").put("namespace","linkup").put("call_id","apps")
                            .put("arguments",new JSONObject().put("query",app.getPackageName()).toString());
                    return new JSONObject().put("status","completed").put("output",new JSONArray().put(call)).toString();
                }
                String transcript=input.getJSONArray("input").toString();
                assertTrue(transcript.contains("LinkUp ("+app.getPackageName()+")"));
                return """
                        {"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"LinkUp found"}]}]}
                        """;
            } catch (org.json.JSONException invalid) {
                throw new AssertionError(invalid);
            }
        },step -> {},null,draft -> {},null,null,() -> true,null,true);
        assertEquals("LinkUp found",answer);
        assertEquals(2,rounds.get());
    }

    private static BufferedReader reader(String data) {return new BufferedReader(new StringReader(data));}

    private static String sign(KeyPair key,JSONObject claims) throws Exception {
        String h = encode("{\"alg\":\"RS256\",\"kid\":\"fixture\"}".getBytes(StandardCharsets.UTF_8));
        String payload = h+"."+encode(claims.toString().getBytes(StandardCharsets.UTF_8));
        Signature signer=Signature.getInstance("SHA256withRSA");
        signer.initSign(key.getPrivate());
        signer.update(payload.getBytes(StandardCharsets.US_ASCII));
        return payload+"."+encode(signer.sign());
    }

    private static String encode(byte[] bytes) {return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
}

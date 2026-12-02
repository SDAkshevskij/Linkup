package io.linkup.app.agent;

import java.net.URI;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class AgentOAuthTest {
    public static void main(String[] args) throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try (var receiver = new ChatGptLoopback()) {
            var attempt = ChatGptOAuth.start(receiver.redirectUri(), "urn:uuid:fixture", null);
            require(attempt.authorizationUri().toString().contains("client_id=dynamic_agent_client"));
            require(attempt.authorizationUri().toString().contains("code_challenge_method=S256"));
            require(!attempt.authorizationUri().toString().contains(attempt.verifier()));
            require(!attempt.state().equals(attempt.nonce()));
            var result = executor.submit(() -> receiver.receive(attempt, Duration.ofSeconds(8)));
            request(receiver.redirectUri(), "?state=stale&code=fake&client_id=oaiapp_canary", 400);
            request(receiver.redirectUri(), "?state="+attempt.state()+"&state=duplicate&code=fake&client_id=oaiapp_canary", 400);
            request(receiver.redirectUri(), "?state="+attempt.state()+"&code=fake&client_id=dynamic_agent_client", 400);
            request(receiver.redirectUri(), "?state="+attempt.state()+"&code=synthetic&client_id=oaiapp_fixture", 200);
            var grant = result.get(10, TimeUnit.SECONDS);
            require(grant.code().equals("synthetic"));
            require(grant.clientId().equals("oaiapp_fixture"));
            require(attempt.exchange(grant).get("redirect_uri").equals(receiver.redirectUri().toString()));
            require(attempt.exchange(grant).get("client_id").equals("oaiapp_fixture"));
        } finally {
            executor.shutdownNow();
        }
        try (var receiver = new ChatGptLoopback()) {
            var attempt = ChatGptOAuth.start(receiver.redirectUri(), "urn:uuid:fixture", "oaiapp_original");
            require(!attempt.authorizationUri().toString().contains("agent_name_hint"));
            reject(() -> attempt.callback("state="+attempt.state()+"&code=x&client_id=oaiapp_different"));
            require(attempt.callback("state="+attempt.state()+"&code=x").clientId().equals("oaiapp_original"));
            require(attempt.callback("state="+attempt.state()+"&error=access_denied").denied());
            var random = new SecureRandom();
            for (int i=0; i<128; i++) {
                String wrong = Long.toUnsignedString(random.nextLong());
                reject(() -> attempt.callback("state="+wrong+"&code=x"));
            }
            reject(() -> ChatGptOAuth.start(URI.create("http://localhost:1455/auth/callback"),"urn:uuid:fixture",null));
        }
    }

    private static void request(URI redirect, String query, int expectedCode) throws Exception {
        try (var connection = new Socket(redirect.getHost(), redirect.getPort())) {
            connection.setSoTimeout(2000);
            String request="GET "+redirect.getPath()+query+" HTTP/1.1\r\nHost: "+redirect.getAuthority()+"\r\nConnection: close\r\n\r\n";
            connection.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            String response=new String(connection.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
            require(response.startsWith("HTTP/1.1 "+expectedCode+" "));
            require(!response.contains(query));
        }
    }

    private static void reject(Throwing work) throws Exception {
        try {
            work.run();
            throw new AssertionError("Invalid OAuth data was accepted");
        } catch (IllegalArgumentException expected) { }
    }

    private static void require(boolean valid) {
        if (!valid) throw new AssertionError("OAuth contract mismatch");
    }

    private interface Throwing { void run() throws Exception; }
}

package io.linkup.app.agent;

import java.io.IOException;
import java.net.URI;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
            registrationSurvivesFailedExchange(attempt, grant);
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

    private static void registrationSurvivesFailedExchange(ChatGptOAuth.Attempt attempt, ChatGptOAuth.Grant grant)
            throws Exception {
        var saved = Files.createTempFile("linkup-test-registration-", ".txt");
        try {
            var outage = new IOException("synthetic transport outage");
            try {
                attempt.exchange(grant, clientId -> Files.writeString(saved, clientId), fields -> {
                    require(fields.get("redirect_uri").equals(attempt.redirect().toString()));
                    require(fields.get("client_id").equals(Files.readString(saved)));
                    throw outage;
                });
                throw new AssertionError("A transport failure was swallowed");
            } catch (IOException expected) {
                require(expected == outage);
                require(Files.readString(saved).equals(grant.clientId()));
            }
            try (var next = new ChatGptLoopback()) {
                var retry = ChatGptOAuth.start(next.redirectUri(), attempt.hostId(), Files.readString(saved));
                require(retry.authorizationUri().toString().contains("client_id=oaiapp_fixture"));
                require(!retry.authorizationUri().toString().contains("client_id=dynamic_agent_client"));
                require(!retry.state().equals(attempt.state()));
                require(!retry.verifier().equals(attempt.verifier()));
            }
            var failure = new IOException("synthetic protected storage failure");
            try {
                attempt.exchange(grant, clientId -> { throw failure; }, fields -> {
                    throw new AssertionError("Exchange invoked before registration was saved");
                });
                throw new AssertionError("An exchange was built after a failed registration write");
            } catch (IOException expected) {
                require(expected == failure);
            }
        } finally {
            Files.delete(saved);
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

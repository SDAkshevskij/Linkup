package io.linkup.app.agent;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

final class ChatGptOAuth {
    static final String ISSUER = "https://auth.openai.com";
    static final String RESOURCE = "https://api.openai.com/v1";
    static final String CALLBACK = "/auth/callback";
    static final String PLAN_SCOPE = "chatgpt.tokens.use.direct";
    private static final String SCOPES = "openid profile email offline_access resource.invoke " + PLAN_SCOPE;
    private static final String DYNAMIC_CLIENT = "dynamic_agent_client";
    private static final SecureRandom RANDOM = new SecureRandom();

    static Attempt start(URI redirect, String hostId, String savedClient) {
        if (!"http".equals(redirect.getScheme()) || !"127.0.0.1".equals(redirect.getHost())
                || redirect.getUserInfo() != null || redirect.getPort() < 1
                || !CALLBACK.equals(redirect.getRawPath()) || redirect.getRawQuery() != null
                || redirect.getFragment() != null) {
            throw new IllegalArgumentException("Invalid callback address");
        }
        if (savedClient != null && !issued(savedClient)) throw new IllegalArgumentException("Invalid registration");
        return new Attempt(redirect, hostId, savedClient, random(), random(), random());
    }

    record Attempt(URI redirect, String hostId, String savedClient, String state, String nonce, String verifier) {
        URI authorizationUri() {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("client_id", savedClient == null ? DYNAMIC_CLIENT : savedClient);
            if (savedClient == null) fields.put("agent_name_hint", "LinkUp");
            fields.put("ext_agent_host_id", hostId);
            fields.put("response_type", "code");
            fields.put("redirect_uri", redirect.toString());
            fields.put("scope", SCOPES);
            fields.put("resource", RESOURCE);
            fields.put("state", state);
            fields.put("nonce", nonce);
            fields.put("code_challenge_method", "S256");
            fields.put("code_challenge", sha256(verifier));
            return URI.create(ISSUER + "/api/accounts/authorize?" + form(fields));
        }

        Grant callback(String rawQuery) {
            Map<String, String> fields = new LinkedHashMap<>();
            if (rawQuery == null || rawQuery.length() > 8192) throw new IllegalArgumentException("Invalid callback");
            for (String part : rawQuery.split("&", -1)) {
                int equals = part.indexOf('=');
                if (equals < 1 || fields.putIfAbsent(decode(part.substring(0, equals)),
                        decode(part.substring(equals + 1))) != null) {
                    throw new IllegalArgumentException("Invalid callback");
                }
            }
            String actualState = fields.get("state");
            if (actualState == null || !MessageDigest.isEqual(bytes(state), bytes(actualState))) {
                throw new IllegalArgumentException("Invalid OAuth state");
            }
            if (fields.containsKey("error")) return new Grant(null, null, true);
            String clientId = fields.get("client_id");
            if (clientId == null) clientId = savedClient;
            if (!issued(clientId) || (savedClient != null && !savedClient.equals(clientId))) {
                throw new IllegalArgumentException("Invalid OAuth registration");
            }
            String code = fields.get("code");
            if (code == null || code.isEmpty() || code.chars().anyMatch(c -> c < 33 || c > 126)) {
                throw new IllegalArgumentException("Invalid authorization code");
            }
            return new Grant(clientId, code, false);
        }

        void exchange(Grant grant, RegistrationStore registrations, TokenExchange exchange) throws Exception {
            if (grant.denied() || !issued(grant.clientId())
                    || (savedClient != null && !savedClient.equals(grant.clientId()))) {
                throw new IllegalArgumentException("Invalid registration for token exchange");
            }
            registrations.save(grant.clientId());
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("grant_type", "authorization_code");
            fields.put("client_id", grant.clientId());
            fields.put("code", grant.code());
            fields.put("code_verifier", verifier);
            fields.put("redirect_uri", redirect.toString());
            fields.put("resource", RESOURCE);
            exchange.submit(fields);
        }
    }

    record Grant(String clientId, String code, boolean denied) {}
    interface RegistrationStore { void save(String clientId) throws Exception; }
    interface TokenExchange { void submit(Map<String,String> fields) throws Exception; }

    static boolean issued(String value) {
        return value != null && !DYNAMIC_CLIENT.equals(value) && value.matches("[a-zA-Z0-9._~-]{1,256}");
    }

    static String form(Map<String, String> fields) {
        StringBuilder form = new StringBuilder();
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            if (form.length() != 0) form.append('&');
            form.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        return form.toString();
    }

    private static String random() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256(String value) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(bytes(value)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }

    private static String encode(String value) {
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }

    private static String decode(String value) {
        try { return URLDecoder.decode(value, "UTF-8"); }
        catch (UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }
}

package io.linkup.app.agent;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;

final class ChatGptHttp {
    static final String TOKEN = ChatGptOAuth.ISSUER + "/api/accounts/oauth/token";
    static final String DISCOVERY = ChatGptOAuth.ISSUER + "/.well-known/openid-configuration";
    static final String KEYS = ChatGptOAuth.ISSUER + "/.well-known/jwks.json";
    static final String MODELS = ChatGptOAuth.RESOURCE + "/models";
    private static final int MAX_BODY = 1024 * 1024;
    private static final int TIMEOUT = 15_000;

    static JSONObject token(Map<String, String> fields, Cancellation cancellation) throws Exception {
        return request(TOKEN, fields, null, cancellation);
    }

    static JSONObject get(String uri, String bearer, Cancellation cancellation) throws Exception {
        return request(uri, null, bearer, cancellation);
    }

    static void revoke(String uri, Map<String, String> fields, Cancellation cancellation) throws Exception {
        if (!isIssuerEndpoint(uri)) throw new IOException("Unexpected revocation endpoint");
        request(uri, fields, null, cancellation);
    }

    static boolean isIssuerEndpoint(String uri) {
        URI endpoint = URI.create(uri);
        return "https".equals(endpoint.getScheme()) && "auth.openai.com".equals(endpoint.getHost())
                && endpoint.getPort() == -1 && endpoint.getUserInfo() == null
                && endpoint.getRawQuery() == null && endpoint.getRawFragment() == null;
    }

    private static JSONObject request(String uri, Map<String, String> fields, String bearer,
                                      Cancellation cancellation) throws Exception {
        if ((bearer != null && !MODELS.equals(uri)) || (bearer == null && !isIssuerEndpoint(uri))) {
            throw new IOException("Unexpected ChatGPT endpoint");
        }
        HttpsURLConnection connection = (HttpsURLConnection) URI.create(uri).toURL().openConnection();
        cancellation.attach(connection);
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(TIMEOUT);
            connection.setReadTimeout(TIMEOUT);
            connection.setRequestProperty("Accept", "application/json");
            if (bearer != null) connection.setRequestProperty("Authorization", "Bearer " + bearer);
            if (fields != null) {
                byte[] form = ChatGptOAuth.form(fields).getBytes(StandardCharsets.UTF_8);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                connection.setFixedLengthStreamingMode(form.length);
                try (OutputStream output = connection.getOutputStream()) { output.write(form); }
            }
            int status = connection.getResponseCode();
            if (status != 200) {
                String error = "";
                try (InputStream input = connection.getErrorStream()) {
                    if (input != null) {
                        String code = new JSONObject(read(input)).optString("error");
                        if ("invalid_grant".equals(code) || "invalid_client".equals(code)) error = code;
                    }
                } catch (Exception unreadable) { /* HTTP status remains authoritative. */ }
                throw new ServiceError(status, error);
            }
            try (InputStream input = connection.getInputStream()) {
                String body = read(input);
                cancellation.check();
                return body.isEmpty() ? new JSONObject() : new JSONObject(body);
            }
        } finally {
            cancellation.detach(connection);
            connection.disconnect();
        }
    }

    private static String read(InputStream input) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int count; (count = input.read(buffer)) != -1; ) {
            if (output.size()+count > MAX_BODY || System.nanoTime() > deadline) {
                throw new IOException("ChatGPT response exceeded its limit");
            }
            output.write(buffer,0,count);
        }
        return new String(output.toByteArray(),StandardCharsets.UTF_8);
    }

    static final class ServiceError extends IOException {
        final int status;
        final String code;
        ServiceError(int status, String code) {
            super("ChatGPT HTTP " + status);
            this.status = status;
            this.code = code;
        }
    }

    static final class Cancellation {
        private HttpsURLConnection connection;
        private boolean cancelled;
        synchronized void check() throws IOException {
            if (cancelled) throw new IOException("ChatGPT operation cancelled");
        }
        synchronized void attach(HttpsURLConnection value) throws IOException {
            check();
            connection = value;
        }
        synchronized void detach(HttpsURLConnection value) {
            if (connection == value) connection = null;
        }
        synchronized void cancel() {
            cancelled = true;
            if (connection != null) connection.disconnect();
        }
    }
}

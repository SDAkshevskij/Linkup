package io.linkup.app.agent;

import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

final class ChatGptResponses {
    private static final String ENDPOINT = ChatGptOAuth.RESOURCE + "/responses";

    static JSONObject run(String access, JSONObject payload, ChatGptHttp.Cancellation cancellation,
                          long deadline) throws Exception {
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
        if (body.length > 256*1024) throw new IOException("Agent input exceeded its limit");
        HttpsURLConnection connection = (HttpsURLConnection) URI.create(ENDPOINT).toURL().openConnection();
        cancellation.attach(connection);
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(15_000);
            connection.setUseCaches(false);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Accept","text/event-stream");
            connection.setRequestProperty("Content-Type","application/json");
            connection.setRequestProperty("Authorization","Bearer "+access);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (var output = connection.getOutputStream()) { output.write(body); }
            int status = connection.getResponseCode();
            if (status != 200) throw new ChatGptHttp.ServiceError(status,"");
            String contentType = connection.getContentType();
            if (contentType == null || !contentType.split(";",2)[0].trim().equalsIgnoreCase("text/event-stream")) {
                throw new IOException("ChatGPT did not return an event stream");
            }
            try (var input = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(),StandardCharsets.UTF_8))) {
                return completed(input,cancellation,deadline);
            }
        } finally {
            cancellation.detach(connection);
            connection.disconnect();
        }
    }

    static JSONObject completed(BufferedReader input, ChatGptHttp.Cancellation cancellation,
                                long deadline) throws Exception {
        StringBuilder line = new StringBuilder(), event = new StringBuilder();
        int remaining = 2*1024*1024;
        while (--remaining >= 0) {
            if (System.nanoTime() > deadline) throw new IOException("Agent response deadline exceeded");
            cancellation.check();
            int character = input.read();
            if (character < 0) break;
            if (character != '\n') {
                line.append((char)character);
                if (line.length()>256*1024) throw new IOException("Agent response line exceeded its limit");
                continue;
            }
            if (line.length() != 0 && line.charAt(line.length()-1)=='\r') line.setLength(line.length()-1);
            if (line.length()==0 && event.length()!=0) {
                JSONObject data = new JSONObject(event.toString());
                String type = data.optString("type");
                if ("response.completed".equals(type)) {
                    JSONObject response = data.getJSONObject("response");
                    if (!"completed".equals(response.opt("status"))) throw new IOException("Invalid completed status");
                    cancellation.check();
                    return response;
                }
                if ("error".equals(type) || "response.failed".equals(type) || "response.incomplete".equals(type)) {
                    throw new IOException("ChatGPT did not complete the response");
                }
                event.setLength(0);
            } else if (line.indexOf("data:")==0) {
                if (event.length()!=0) event.append('\n');
                int start = line.length()>5 && line.charAt(5)==' ' ? 6 : 5;
                event.append(line,start,line.length());
                if (event.length()>256*1024) throw new IOException("Agent event exceeded its limit");
            }
            line.setLength(0);
        }
        throw new IOException("ChatGPT stream ended without a completed response");
    }
}

package io.linkup.app.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

final class ChatGptLoopback implements AutoCloseable {
    private static final int MAX_REQUEST_BYTES = 16 * 1024;
    private final ServerSocket listener;
    private volatile Socket active;

    ChatGptLoopback() throws IOException {
        listener = new ServerSocket();
        try { listener.bind(new InetSocketAddress("127.0.0.1", 0), 8); }
        catch (IOException failure) { listener.close(); throw failure; }
    }

    URI redirectUri() {
        return URI.create("http://127.0.0.1:" + listener.getLocalPort() + ChatGptOAuth.CALLBACK);
    }

    ChatGptOAuth.Grant receive(ChatGptOAuth.Attempt attempt, Duration timeout) throws IOException {
        long deadline = System.nanoTime() + timeout.toNanos();
        if (!redirectUri().equals(attempt.redirect())) throw new IllegalArgumentException("Callback mismatch");
        try {
            while (!listener.isClosed() && System.nanoTime() < deadline) {
                listener.setSoTimeout(remaining(deadline));
                try (Socket client = listener.accept()) {
                    active = client;
                    if (listener.isClosed()) throw new IOException("Sign-in closed");
                    ChatGptOAuth.Grant callback = handle(client, attempt, deadline);
                    if (callback != null) return callback;
                } finally {
                    active = null;
                }
            }
            throw new SocketTimeoutException("Sign-in expired");
        } finally {
            close();
        }
    }

    private ChatGptOAuth.Grant handle(Socket client, ChatGptOAuth.Attempt attempt, long deadline) {
        try {
            long requestDeadline = Math.min(deadline, System.nanoTime() + TimeUnit.SECONDS.toNanos(3));
            String request = readHeaders(client, requestDeadline);
            String[] lines = request.split("\r\n");
            String[] first = lines[0].split(" ", -1);
            if (first.length != 3 || !"GET".equals(first[0]) || !"HTTP/1.1".equals(first[2])
                    || !first[1].startsWith(ChatGptOAuth.CALLBACK + "?")) {
                throw new IllegalArgumentException("Unexpected HTTP request");
            }
            String host = null;
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon < 1) throw new IllegalArgumentException("Invalid HTTP header");
                if ("host".equalsIgnoreCase(lines[i].substring(0, colon))) {
                    if (host != null) throw new IllegalArgumentException("Duplicate host");
                    host = lines[i].substring(colon + 1).trim();
                }
            }
            if (!redirectUri().getAuthority().equals(host)) throw new IllegalArgumentException("Invalid host");
            URI target = URI.create(first[1]);
            if (target.getFragment() != null) throw new IllegalArgumentException("Unexpected fragment");
            ChatGptOAuth.Grant grant = attempt.callback(target.getRawQuery());
            reply(client, true);
            return grant;
        } catch (IllegalArgumentException | IOException rejected) {
            reply(client, false);
            return null;
        }
    }

    private static String readHeaders(Socket client, long deadline) throws IOException {
        InputStream input = client.getInputStream();
        ByteArrayOutputStream headers = new ByteArrayOutputStream();
        int tail = 0;
        while (headers.size() < MAX_REQUEST_BYTES && System.nanoTime() < deadline) {
            client.setSoTimeout(remaining(deadline));
            int next = input.read();
            if (next < 0 || next > 127) break;
            headers.write(next);
            tail = (tail << 8) | next;
            if (tail == 0x0d0a0d0a) return new String(headers.toByteArray(), StandardCharsets.US_ASCII);
        }
        throw new IOException("Invalid callback request");
    }

    private static int remaining(long deadline) {
        return (int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
    }

    private static void reply(Socket client, boolean accepted) {
        String status = accepted ? "200 OK" : "400 Bad Request";
        String message = accepted ? "Return to LinkUp to check sign-in." : "This LinkUp sign-in request could not be accepted.";
        String response = "HTTP/1.1 " + status + "\r\nContent-Type: text/plain; charset=UTF-8\r\n"
                + "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n"
                + "Content-Security-Policy: default-src 'none'; frame-ancestors 'none'\r\n"
                + "X-Content-Type-Options: nosniff\r\nConnection: close\r\n"
                + "Content-Length: " + message.length() + "\r\n\r\n" + message;
        try { client.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII)); }
        catch (IOException disconnected) { /* The browser may already have returned control. */ }
    }

    @Override public void close() throws IOException {
        try { listener.close(); }
        finally {
            Socket client = active;
            if (client != null) client.close();
        }
    }
}

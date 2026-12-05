package dev.somgester.sylph;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

final class WorkModeStream {

    private static final int MAX_EVENT_LENGTH = 8192;

    private static final int MAX_LINES = 500;

    private static final Gson JSON = new Gson();

    private record Event(String type, Integer line, String code, String explanation) { }

    private final URI endpoint;

    WorkModeStream(URI endpoint) {
        if (!AuthConfiguration.safeEndpoint(endpoint)
                || endpoint.getRawQuery() != null) {
            throw new IllegalArgumentException("Work Mode requires an HTTPS or loopback HTTP endpoint.");
        }
        this.endpoint = endpoint;
    }

    void read(String prompt, Consumer<WorkModeReveal.Line> receive) throws IOException {
        var connection = (HttpURLConnection) endpoint.toURL().openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Accept", "application/x-ndjson");
        byte[] request = JSON.toJson(Map.of("prompt", prompt)).getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(request.length);
        try {
            try (var body = connection.getOutputStream()) {
                body.write(request);
            }
            if (connection.getResponseCode() != 200) {
                throw new IOException("Work Mode server returned HTTP " + connection.getResponseCode() + ".");
            }
            try (var reader = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8))) {
                readEvents(reader, receive);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void readEvents(BufferedReader reader, Consumer<WorkModeReveal.Line> receive) throws IOException {
        for (int expected = 1; !Thread.currentThread().isInterrupted(); expected++) {
            Event event;
            try {
                event = JSON.fromJson(readEvent(reader), Event.class);
            } catch (JsonParseException invalid) {
                throw new IOException("Work Mode server sent invalid JSON.", invalid);
            }
            if (event != null && "done".equals(event.type())) {
                return;
            }
            if (event == null || !"line".equals(event.type()) || event.line() == null || event.line() != expected
                    || expected > MAX_LINES || event.code() == null
                    || event.code().indexOf('\n') >= 0 || event.code().indexOf('\r') >= 0) {
                throw new IOException("Work Mode server sent an invalid code line.");
            }
            receive.accept(new WorkModeReveal.Line(event.line(), event.code(),
                    Optional.ofNullable(event.explanation())));
        }
    }

    private static String readEvent(BufferedReader reader) throws IOException {
        var result = new StringBuilder();
        while (!Thread.currentThread().isInterrupted()) {
            int next = reader.read();
            if (next == '\n') {
                return result.toString();
            }
            if (next == -1) {
                throw new IOException("Work Mode stream ended before completion.");
            }
            if (result.length() == MAX_EVENT_LENGTH) {
                throw new IOException("Work Mode server sent an oversized event.");
            }
            result.append((char) next);
        }
        throw new IOException("Work Mode stream was interrupted.");
    }
}

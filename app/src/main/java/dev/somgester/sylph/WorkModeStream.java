package dev.somgester.sylph;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

final class WorkModeStream {

    static final String ACCESS_TOKEN_ENV = "SYLPH_WORK_MODE_ACCESS_TOKEN";

    private static final int MAX_EVENT_LENGTH = 8192;

    private static final int MAX_LINES = 500;

    private static final Gson JSON = new Gson();

    private record Event(String type, Integer line, String code, String explanation, String error) { }

    private final URI endpoint;

    private final String accessToken;

    static final class LocalAccessDenied extends IOException {

        private static final long serialVersionUID = 1L;
    }

    static final class CredentialsRequired extends IOException {

        private static final long serialVersionUID = 1L;
    }

    static final class Busy extends IOException {

        private static final long serialVersionUID = 1L;
    }

    static final class BifrostRejected extends IOException {

        private static final long serialVersionUID = 1L;

        BifrostRejected(String error) {
            super(switch (error) {
                case "invalid_key" -> "Bifrost rejected the key. Check it in Account Settings.";
                case "access_denied" -> "Bifrost denied access. Check the key’s permissions and model ID.";
                case "usage_limit" -> "Bifrost reported a usage limit. Check your quota or try again later.";
                case "base_url_required" -> "Enter a valid Bifrost base URL in Account Settings.";
                case "base_url_conflict" -> "The local server uses a different gateway URL. Check Account Settings.";
                case null, default -> "Bifrost could not complete the request.";
            });
        }
    }

    WorkModeStream(URI endpoint) {
        this(endpoint, System.getenv(ACCESS_TOKEN_ENV));
    }

    WorkModeStream(URI endpoint, String accessToken) {
        if (!AuthConfiguration.safeEndpoint(endpoint)
                || endpoint.getRawQuery() != null) {
            throw new IllegalArgumentException("Work Mode requires an HTTPS or loopback HTTP endpoint.");
        }
        this.endpoint = endpoint;
        this.accessToken = isLocalDemo() || localProvider() != null ? accessToken : null;
    }

    static WorkModeStream configured(String endpoint) {
        try {
            return endpoint == null || endpoint.isBlank() ? null : new WorkModeStream(URI.create(endpoint.strip()));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static String failureMessage(Throwable failure, WorkModeCredentials.Provider provider, String fallback) {
        return switch (failure) {
            case CredentialsRequired missing -> "Set your " + provider + " key and model in Account settings.";
            case LocalAccessDenied denied ->
                    "Set the same SYLPH_WORK_MODE_ACCESS_TOKEN for Sylph and the local server.";
            case Busy busy -> "Work Mode is busy. Try again shortly.";
            case BifrostRejected rejected -> rejected.getMessage();
            case null, default -> fallback;
        };
    }

    void read(String prompt, Consumer<WorkModeReveal.Line> receive) throws IOException {
        read(prompt, null, receive);
    }

    boolean isLocalDemo() {
        return "http".equals(endpoint.getScheme()) && "127.0.0.1".equals(endpoint.getHost())
                && "/work".equals(endpoint.getRawPath());
    }

    String answer(String prompt, WorkModeCredentials.Entry credentials) throws IOException {
        var answer = new StringBuilder();
        read(prompt, credentials, line -> line.explanation().filter(text -> !text.isBlank()).ifPresent(text -> {
            if (answer.length() < MAX_EVENT_LENGTH) {
                if (!answer.isEmpty()) {
                    answer.append('\n');
                }
                answer.append(text, 0, Math.min(text.length(), MAX_EVENT_LENGTH - answer.length()));
            }
        }));
        if (answer.isEmpty()) {
            throw new IOException("Work Mode server returned no explanation.");
        }
        return answer.toString();
    }

    WorkModeCredentials.Provider localProvider() {
        if ("http".equals(endpoint.getScheme()) && "127.0.0.1".equals(endpoint.getHost())) {
            for (var provider : WorkModeCredentials.Provider.values()) {
                if (provider.route().equals(endpoint.getRawPath())) {
                    return provider;
                }
            }
        }
        return null;
    }

    String bifrostGatewayHost() throws IOException {
        if (localProvider() != WorkModeCredentials.Provider.BIFROST) {
            throw new IOException("Work Mode is not configured for local Bifrost.");
        }
        validateAccessToken();
        var connection = (HttpURLConnection) endpoint.toURL().openConnection(Proxy.NO_PROXY);
        try {
            connection.setConnectTimeout(2000);
            connection.setReadTimeout(2000);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            if (accessToken != null) {
                connection.setRequestProperty("X-Sylph-Work-Token", accessToken);
            }
            if (connection.getResponseCode() != 204) {
                throw new IOException("The local Work Mode server did not report a Bifrost host.");
            }
            String host = connection.getHeaderField("X-Sylph-Bifrost-Host");
            if (host == null && "session".equals(connection.getHeaderField("X-Sylph-Bifrost-URL-Input"))) {
                return null;
            }
            if (host != null && host.length() <= 260) {
                URI address = URI.create("https://" + host);
                if (address.getHost() != null && address.getUserInfo() == null && host.equals(address.getRawAuthority())
                        && address.getPort() != 0 && address.getPort() <= 65535) {
                    return host;
                }
            }
            throw new IOException("The local Work Mode server reported an invalid Bifrost host.");
        } catch (IllegalArgumentException invalid) {
            throw new IOException("The local Work Mode server reported an invalid Bifrost host.");
        } finally {
            connection.disconnect();
        }
    }

    private void validateAccessToken() throws LocalAccessDenied {
        if (accessToken != null && !accessToken.matches("[A-Za-z0-9_-]{32,256}")) {
            throw new LocalAccessDenied();
        }
    }

    void read(String prompt, WorkModeCredentials.Entry credentials, Consumer<WorkModeReveal.Line> receive)
            throws IOException {
        read(prompt, credentials, null, receive);
    }

    void read(String prompt, WorkModeCredentials.Entry credentials, String effort,
            Consumer<WorkModeReveal.Line> receive)
            throws IOException {
        var provider = localProvider();
        if (credentials != null && provider != credentials.provider()) {
            throw new IllegalArgumentException("Credentials require a matching local Work Mode provider.");
        }
        validateAccessToken();
        var gatewayBase = credentials == null ? null : credentials.baseUrl();
        var url = (gatewayBase == null ? endpoint : endpoint.resolve(provider.route() + "/session")).toURL();
        var connection = (HttpURLConnection) (provider != null || isLocalDemo()
                ? url.openConnection(Proxy.NO_PROXY) : url.openConnection());
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Accept", "application/x-ndjson");
        if (accessToken != null) {
            connection.setRequestProperty("X-Sylph-Work-Token", accessToken);
        }
        if (credentials != null) {
            connection.setRequestProperty("Authorization", "Bearer " + credentials.key());
            connection.setRequestProperty("X-Sylph-Model", credentials.model());
        }
        if (gatewayBase != null) {
            connection.setRequestProperty("X-Sylph-Bifrost-Base-URL", gatewayBase);
        }
        var payload = effort == null ? Map.of("prompt", prompt) : Map.of("prompt", prompt, "effort", effort);
        byte[] request = JSON.toJson(payload).getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(request.length);
        try {
            try (var body = connection.getOutputStream()) {
                body.write(request);
            }
            int status = connection.getResponseCode();
            if (status == 401 && (provider != null || isLocalDemo())
                    && "SylphLocal".equals(connection.getHeaderField("WWW-Authenticate"))) {
                throw new LocalAccessDenied();
            }
            if (status == 401 && provider != null && credentials == null) {
                throw new CredentialsRequired();
            }
            if (status == 429) {
                throw new Busy();
            }
            if (provider == WorkModeCredentials.Provider.BIFROST && status == 422) {
                throw new BifrostRejected("base_url_required");
            }
            if (provider == WorkModeCredentials.Provider.BIFROST && status == 409) {
                throw new BifrostRejected("base_url_conflict");
            }
            if (status != 200) {
                throw new IOException("Work Mode server returned HTTP " + status + ".");
            }
            try (var reader = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8))) {
                readEvents(reader, receive, provider);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void readEvents(BufferedReader reader, Consumer<WorkModeReveal.Line> receive,
            WorkModeCredentials.Provider provider) throws IOException {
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
            if (provider == WorkModeCredentials.Provider.BIFROST && event != null && "error".equals(event.type())) {
                throw new BifrostRejected(event.error());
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

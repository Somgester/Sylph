package dev.somgester.sylph;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/** One short-lived, loopback-only listener. Invalid requests never consume a legitimate login attempt. */
final class OAuthCallback implements AutoCloseable {

    private final HttpServer server;

    private final ExecutorService worker = Executors.newVirtualThreadPerTaskExecutor();

    private final CompletableFuture<Map<String, String>> result = new CompletableFuture<>();

    private final URI uri;

    OAuthCallback(int port, String path, String state, String issuer, boolean codeRequired) throws IOException {
        this(port, path, state, issuer, codeRequired, () -> null);
    }

    OAuthCallback(int port, String path, String state, String issuer, boolean codeRequired,
            Supplier<URI> returnTarget) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 8);
        uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
        server.setExecutor(worker);
        server.createContext("/", exchange -> receive(exchange, state, issuer, codeRequired, returnTarget));
        server.start();
    }

    URI uri() {
        return uri;
    }

    Map<String, String> await(Duration timeout) throws IOException, InterruptedException {
        try {
            return result.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException error) {
            throw new IOException("Browser sign-in timed out. Try again when ready.");
        } catch (ExecutionException error) {
            throw new IOException("Sign-in was cancelled or denied in the browser.");
        }
    }

    private synchronized void receive(HttpExchange exchange, String state, String issuer, boolean codeRequired,
            Supplier<URI> returnTarget) throws IOException {
        try (exchange) {
            if (!exchange.getRequestMethod().equals("GET")) {
                reply(exchange, 405, "Only browser callbacks are accepted.");
                return;
            }
            if (!exchange.getRequestURI().getRawPath().equals(uri.getRawPath())
                    || !uri.getRawAuthority().equals(exchange.getRequestHeaders().getFirst("Host"))) {
                reply(exchange, 404, "Unknown callback.");
                return;
            }
            Map<String, String> parameters;
            try {
                parameters = query(exchange.getRequestURI().getRawQuery());
            } catch (IllegalArgumentException error) {
                reply(exchange, 400, "Invalid callback parameters.");
                return;
            }
            if (!constant(state, parameters.get("state"))
                    || parameters.containsKey("iss") && !issuer.equals(parameters.get("iss"))) {
                reply(exchange, 400, "Callback does not match the active sign-in attempt.");
            } else if (result.isDone()) {
                reply(exchange, 410, "This sign-in attempt has already completed.");
            } else if (parameters.containsKey("error")) {
                reply(exchange, 200, "Sign-in cancelled. Return to Sylph.");
                result.completeExceptionally(new IOException("Authorization denied."));
            } else if (codeRequired && (!parameters.containsKey("code") || parameters.get("code").isBlank())) {
                reply(exchange, 400, "Missing authorization code.");
            } else {
                // Send the response before unblocking the worker, which closes this server.
                confirmation(exchange, "Browser step complete",
                        codeRequired ? "Return to Sylph to finish sign-in. You can close this tab."
                                : "Return to Sylph to finish signing out. You can close this tab.",
                        returnTarget.get());
                result.complete(parameters);
            }
        }
    }

    static Map<String, String> query(String query) {
        if (query == null || query.length() > 8192) {
            throw new IllegalArgumentException("Missing or oversized query.");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
            String value = parts.length < 2 ? "" : URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
            if (result.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException("Duplicate callback parameter.");
            }
        }
        return result;
    }

    private static boolean constant(String expected, String actual) {
        return actual != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    static void reply(HttpExchange exchange, int code, String text) throws IOException {
        send(exchange, code, text, "text/plain", "default-src 'none'; frame-ancestors 'none'");
    }

    static void confirmation(HttpExchange exchange, String heading, String message, URI target) throws IOException {
        // The markup uses fixed application copy and an app-generated loopback URL.
        String button = target == null ? "" : """
                <form action="%s" method="post"><button>Back to Sylph</button></form>
                """.formatted(target);
        String html = """
                <!doctype html><html lang="en"><meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>Sylph · Browser sign-in</title>
                <style>
                :root { color-scheme: light dark; font-family: system-ui,sans-serif; }
                body { display: grid; place-items: center; min-height: 90vh; margin: 0; padding: 1rem; }
                main { max-width: 27rem; padding: 2rem; border: 1px solid GrayText; border-radius: 1rem; }
                h1 { margin: .4rem 0; font-size: 1.6rem; }
                p { line-height: 1.5; }
                button { padding: .65rem 1rem; border: 0; border-radius: .6rem;
                         background: #176879; color: white; font: inherit; cursor: pointer; }
                </style>
                <main><strong>Sylph</strong><h1>%s</h1><p>%s</p>%s</main></html>
                """.formatted(heading, message, button);
        String formAction = target == null ? "'none'" : "http://" + target.getRawAuthority();
        send(exchange, 200, html, "text/html",
                "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; style-src 'unsafe-inline'; form-action "
                        + formAction);
    }

    private static void send(HttpExchange exchange, int code, String text, String contentType, String policy)
            throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        exchange.getResponseHeaders().set("Content-Security-Policy", policy);
        exchange.sendResponseHeaders(code, body.length);
        exchange.getResponseBody().write(body);
        exchange.getResponseBody().close();
    }

    @Override
    public void close() {
        server.stop(0);
        worker.close();
    }
}

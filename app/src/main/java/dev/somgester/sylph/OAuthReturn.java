package dev.somgester.sylph;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Serves one short-lived browser action without holding the OAuth callback port open. */
final class OAuthReturn implements AutoCloseable {

    private HttpServer server;

    private URI target;

    private Runnable activate;

    private Instant expires;

    private boolean closed;

    synchronized URI issue(Runnable action) {
        if (closed) {
            return null;
        }
        if (server == null) {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
                server.createContext("/", this::receive);
                server.start();
            } catch (IOException unavailable) {
                return null;
            }
        }
        target = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/return/" + UUID.randomUUID());
        activate = action;
        expires = Instant.now().plus(Duration.ofMinutes(2));
        return target;
    }

    private void receive(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"POST".equals(exchange.getRequestMethod())) {
                OAuthCallback.reply(exchange, 405, "Use the Back to Sylph button.");
                return;
            }
            Runnable action = takeAction(exchange);
            if (action == null) {
                OAuthCallback.reply(exchange, 404, "This button has expired. Switch to Sylph to continue.");
                return;
            }
            action.run();
            OAuthCallback.confirmation(exchange, "You can close this tab.",
                    "If Sylph stays in the background, switch to it from your taskbar.", null);
        }
    }

    private synchronized Runnable takeAction(HttpExchange exchange) {
        if (target == null || !target.getRawAuthority().equals(exchange.getRequestHeaders().getFirst("Host"))
                || !target.getRawPath().equals(exchange.getRequestURI().getRawPath())
                || exchange.getRequestURI().getRawQuery() != null || !Instant.now().isBefore(expires)) {
            return null;
        }
        Runnable action = activate;
        activate = null;
        target = null;
        return action;
    }

    @Override
    public synchronized void close() {
        closed = true;
        target = null;
        activate = null;
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }
}

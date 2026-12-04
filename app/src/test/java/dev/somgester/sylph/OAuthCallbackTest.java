package dev.somgester.sylph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class OAuthCallbackTest {

    @Test
    void returnButtonWorksOnceAfterTheSignInListenerCloses() throws Exception {
        var activations = new AtomicInteger();
        try (var browserReturn = new OAuthReturn(); var http = HttpClient.newHttpClient()) {
            URI target;
            try (var callback = new OAuthCallback(0, "/oauth/callback", "expected", "https://issuer.example",
                    true, () -> browserReturn.issue(activations::incrementAndGet))) {
                var failed = OidcTestServer.get(URI.create(callback.uri() + "?code=wrong&state=foreign"));
                assertEquals(400, failed.statusCode());
                var response = OidcTestServer.get(URI.create(callback.uri() + "?code=private-code&state=expected"));
                assertEquals(200, response.statusCode());
                assertTrue(response.body().contains("Back to Sylph"));
                assertTrue(!response.body().contains("private-code"));
                var form = Pattern.compile("<form action=\"([^\"]+)\" method=\"post\">").matcher(response.body());
                assertTrue(form.find());
                target = URI.create(form.group(1));
                assertEquals("127.0.0.1", target.getHost());
                assertEquals("private-code", callback.await(Duration.ofSeconds(1)).get("code"));
            }
            assertEquals(405, OidcTestServer.get(target).statusCode());
            var wrong = HttpRequest.newBuilder(target.resolve("/return/wrong"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            assertEquals(404, http.send(wrong, HttpResponse.BodyHandlers.discarding()).statusCode());
            assertEquals(0, activations.get());
            var click = HttpRequest.newBuilder(target).POST(HttpRequest.BodyPublishers.noBody()).build();
            assertTrue(http.send(click, HttpResponse.BodyHandlers.ofString()).body().contains("close this tab"));
            assertEquals(404, http.send(click, HttpResponse.BodyHandlers.discarding()).statusCode());
            assertEquals(1, activations.get());
        }
    }

    @Test
    void rejectsForeignStateDuplicateParametersWrongIssuerAndPathsWithoutConsumingAttempt() throws Exception {
        try (var callback = new OAuthCallback(0, "/oauth/callback", "expected", "https://issuer.example", true)) {
            String base = callback.uri().toString();
            assertEquals(400, OidcTestServer.get(URI.create(base + "?code=bad&state=foreign")).statusCode());
            assertEquals(400, OidcTestServer.get(
                    URI.create(base + "?code=x&state=expected&state=expected")).statusCode());
            assertEquals(400, OidcTestServer.get(URI.create(base
                    + "?code=x&state=expected&iss=https%3A%2F%2Fforeign.example")).statusCode());
            assertEquals(404, OidcTestServer.get(URI.create(base + "/extra?code=x&state=expected")).statusCode());
            assertEquals(400, OidcTestServer.get(URI.create(base + "?state=expected")).statusCode());
            assertEquals(200, OidcTestServer.get(URI.create(base + "?code=good&state=expected")).statusCode());
            assertEquals("good", callback.await(Duration.ofSeconds(1)).get("code"));
            assertEquals(410, OidcTestServer.get(URI.create(base + "?code=good&state=expected")).statusCode());
        }
    }

    @Test
    void denialCompletesAttemptWithoutEchoingQueryDataIntoBrowserResponse() throws Exception {
        try (var callback = new OAuthCallback(0, "/oauth/callback", "expected", "https://issuer.example", true)) {
            var response = OidcTestServer.get(URI.create(callback.uri()
                    + "?state=expected&error=access_denied&error_description=SECRET"));
            assertEquals("no-store", response.headers().firstValue("cache-control").orElseThrow());
            assertTrue(response.body().contains("cancelled"));
            assertTrue(!response.body().contains("SECRET"));
            assertThrows(IOException.class, () -> callback.await(Duration.ofSeconds(1)));
        }
    }
}

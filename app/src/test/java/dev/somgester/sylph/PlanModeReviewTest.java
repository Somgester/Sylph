package dev.somgester.sylph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class PlanModeReviewTest {

    @BeforeAll
    static void initialize() throws InterruptedException {
        FxTestSupport.initialize();
    }

    @Test
    void reviewsOnlyTheGoalAndCriteriaOnRequestAndKeepsTheDraftLocal() throws Exception {
        var received = new AtomicReference<String>();
        var authorization = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/work/openai", exchange -> {
            try (exchange) {
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] response = """
                        {"type":"line","line":1,"code":"","explanation":"Start by testing a single shortcut."}
                        {"type":"done"}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            var stream = new WorkModeStream(URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                    + "/work/openai"), null);
            var credentials = new WorkModeCredentials();
            var provider = WorkModeCredentials.Provider.OPENAI;
            credentials.set(provider, "fixture-key", "fixture-model");
            var page = FxTestSupport.onFxThread(() -> {
                var plan = new PlanModePage(() -> { }, null, new PlanModeWebSearch(), uri -> { },
                        null, null, stream, credentials.current(provider));
                new Scene(plan, 650, 550);
                ((TextField) plan.lookup("#plan-mode-goal")).setText("Add shortcuts");
                ((TextField) plan.lookup("#plan-mode-done")).setText("Find shortcuts in Settings");
                ((ToggleButton) plan.lookup("#plan-mode-show-feasibility")).fire();
                plan.applyCss();
                plan.layout();
                ((TextArea) plan.lookup("#plan-mode-evidence")).setText("Private evidence note");
                assertNull(received.get());
                ((Button) plan.lookup("#plan-mode-review")).fire();
                return plan;
            });
            try {
                FxTestSupport.await(() -> "Start by testing a single shortcut."
                        .equals(((TextArea) page.lookup("#plan-mode-review-result")).getText()));
                String prompt = JsonParser.parseString(received.get()).getAsJsonObject().get("prompt").getAsString();
                assertEquals("Bearer fixture-key", authorization.get());
                assertTrue(prompt.contains("Add shortcuts"));
                assertTrue(prompt.contains("Find shortcuts in Settings"));
                assertFalse(prompt.contains("Private evidence note"));
                FxTestSupport.onFxThread(() -> {
                    assertTrue(((TextArea) page.lookup("#plan-mode-output")).getText().isEmpty());
                    ((TextField) page.lookup("#plan-mode-goal")).setText("Change scope");
                    assertTrue(((TextArea) page.lookup("#plan-mode-review-result")).getText().isEmpty());
                    return null;
                });
            } finally {
                FxTestSupport.onFxThread(() -> {
                    page.close();
                    return null;
                });
            }
        } finally {
            server.stop(0);
        }
    }
}

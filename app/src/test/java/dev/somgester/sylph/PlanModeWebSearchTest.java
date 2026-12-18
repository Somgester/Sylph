package dev.somgester.sylph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class PlanModeWebSearchTest {

    @BeforeAll
    static void initialize() throws InterruptedException {
        FxTestSupport.initialize();
    }

    @Test
    void planSendsOnlyTheWebQueryAndIncludesOnlyTheChosenArticle() throws Exception {
        var requested = new AtomicReference<String>();
        var opened = new AtomicReference<URI>();
        var article = URI.create("https://en.wikipedia.org/?curid=123");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/search", exchange -> {
                try (exchange) {
                    String query = exchange.getRequestURI().getRawQuery();
                    if (query.endsWith("unavailable")) {
                        exchange.sendResponseHeaders(503, -1);
                        return;
                    }
                    requested.set(query);
                    byte[] body = """
                            {"pages":[{"id":123,"title":"Piece table"},{"id":456,"title":"Gap buffer"}]}
                            """.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
            var webSearch = new PlanModeWebSearch(URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                    + "/search"));
            PlanModePage page = FxTestSupport.onFxThread(() -> {
                var plan = new PlanModePage(() -> { }, null, webSearch, opened::set);
                new Scene(plan, 640, 420);
                ((TextField) plan.lookup("#plan-mode-goal")).setText("Private editing goal");
                ((TextField) plan.lookup("#plan-mode-done")).setText("Private success criteria");
                ((ToggleButton) plan.lookup("#plan-mode-show-sources")).fire();
                plan.applyCss();
                plan.layout();
                ((TextField) plan.lookup("#plan-mode-web-query")).setText("piece table & undo");
                ((Button) plan.lookup("#plan-mode-web-search")).fire();
                return plan;
            });
            try {
                FxTestSupport.await(() -> ((ListView<?>) page.lookup("#plan-mode-web-matches")).getItems().size() == 2);
                assertEquals("limit=8&q=piece+table+%26+undo", requested.get());
                FxTestSupport.onFxThread(() -> {
                    ((ListView<?>) page.lookup("#plan-mode-web-matches")).getSelectionModel().selectFirst();
                    ((Button) page.lookup("#plan-mode-open-article")).fire();
                    assertEquals(article, opened.get());
                    ((Button) page.lookup("#plan-mode-add-article")).fire();
                    ((Button) page.lookup("#plan-mode-draft")).fire();
                    String draft = ((TextArea) page.lookup("#plan-mode-output")).getText();
                    assertTrue(draft.contains("## Sources\n- " + article));
                    assertFalse(draft.contains("curid=456"));
                    ((ToggleButton) page.lookup("#plan-mode-show-sources")).fire();
                    ((TextField) page.lookup("#plan-mode-web-query")).setText("unavailable");
                    ((Button) page.lookup("#plan-mode-web-search")).fire();
                    return null;
                });
                FxTestSupport.await(() -> ((Label) page.lookup("#plan-mode-web-status")).getText().contains("failed"));
                FxTestSupport.onFxThread(() -> {
                    assertEquals(List.of(article.toString()),
                            ((ListView<?>) page.lookup("#plan-mode-chosen-sources")).getItems());
                    assertTrue(((ListView<?>) page.lookup("#plan-mode-web-matches")).getItems().isEmpty());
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

package dev.somgester.sylph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class WorkModeStreamTest {

    @BeforeAll
    static void initialize() throws Exception {
        FxTestSupport.initialize();
    }

    @ParameterizedTest
    @EnumSource(WorkModeCredentials.Provider.class)
    void accountSettingsCredentialsReachOnlyTheLocalProviderRoute(WorkModeCredentials.Provider provider)
            throws Exception {
        var credentials = new WorkModeCredentials();
        String model = provider == WorkModeCredentials.Provider.BIFROST ? "fabric/team/coding-model" : "fixture-model";
        String base = provider == WorkModeCredentials.Provider.BIFROST ? "https://gateway.example/team/openai/v1" : "";
        FxTestSupport.onFxThread(() -> {
            try (var controller = new AccountController(null, uri -> { });
                    var account = new AccountPage(controller, () -> { }, credentials, null)) {
                new Scene(account, 650, 550);
                account.applyCss();
                account.layout();
                @SuppressWarnings("unchecked")
                var selection = (javafx.scene.control.ComboBox<WorkModeCredentials.Provider>)
                        account.lookup("#account-provider");
                selection.setValue(provider);
                var key = (TextField) account.lookup("#account-provider-key");
                key.setText("fixture-key");
                var modelField = (TextField) account.lookup("#account-provider-model");
                var baseField = (TextField) account.lookup("#account-bifrost-base-url");
                var save = (Button) account.lookup("#account-provider-save");
                modelField.setText(model);
                baseField.setText(base);
                save.fire();
                assertTrue(key.getText().isEmpty());
                assertEquals(model, credentials.current(provider).model());
                assertEquals(provider, credentials.activeProvider());
                ((Button) account.lookup("#account-provider-clear")).fire();
                assertNull(credentials.current(provider));
                assertNull(credentials.activeProvider());
                key.setText("fixture-key");
                baseField.setText(base);
                save.fire();
            }
            return null;
        });
        var received = new AtomicReference<List<String>>();
        HttpServer server = server();
        server.createContext(provider.route(), exchange -> {
            try (exchange) {
                var baseHeader = exchange.getRequestHeaders().getFirst("X-Sylph-Bifrost-Base-URL");
                received.set(List.of(exchange.getRequestHeaders().getFirst("Authorization"),
                        exchange.getRequestHeaders().getFirst("X-Sylph-Model"),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                        exchange.getRequestURI().getPath(),
                        baseHeader == null ? "" : baseHeader));
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write("{\"type\":\"done\"}\n".getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        try {
            var local = new WorkModeStream(endpoint(server).resolve(provider.route()));
            local.read("prompt", credentials.current(provider), "somgester", line -> { });
            assertEquals(List.of("Bearer fixture-key", model), received.get().subList(0, 2));
            var payload = JsonParser.parseString(received.get().get(2)).getAsJsonObject();
            assertEquals("prompt", payload.get("prompt").getAsString());
            assertEquals("somgester", payload.get("effort").getAsString());
            assertEquals(provider.route() + (base.isEmpty() ? "" : "/session"), received.get().get(3));
            assertEquals(base, received.get().get(4));
            var other = provider == WorkModeCredentials.Provider.OPENAI
                    ? WorkModeCredentials.Provider.CLAUDE : WorkModeCredentials.Provider.OPENAI;
            var mismatched = new WorkModeStream(endpoint(server).resolve(other.route()));
            assertThrows(IllegalArgumentException.class,
                    () -> mismatched.read("prompt", credentials.current(provider), line -> { }));
            var demo = new WorkModeStream(endpoint(server));
            assertThrows(IllegalArgumentException.class,
                    () -> demo.read("prompt", credentials.current(provider), line -> { }));
            var remote = new WorkModeStream(URI.create("https://example.test" + provider.route()));
            assertThrows(IllegalArgumentException.class,
                    () -> remote.read("prompt", credentials.current(provider), line -> { }));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void managedAccountCanSwitchSavedProvidersWithoutMovingABifrostKeyToAnotherGateway() throws Exception {
        var credentials = new WorkModeCredentials();
        var bifrost = WorkModeCredentials.Provider.BIFROST;
        var openai = WorkModeCredentials.Provider.OPENAI;
        String savedBase = "https://gateway.example/openai/v1";
        credentials.set(bifrost, "fixture-key", "fixture-model", savedBase);
        credentials.set(openai, "another-key", "another-model");
        FxTestSupport.onFxThread(() -> {
            try (var controller = new AccountController(null, uri -> { });
                    var account = new AccountPage(controller, () -> { }, credentials, null, true)) {
                new Scene(account, 650, 550);
                account.applyCss();
                account.layout();
                @SuppressWarnings("unchecked")
                var provider = (javafx.scene.control.ComboBox<WorkModeCredentials.Provider>)
                        account.lookup("#account-provider");
                assertEquals(openai, provider.getValue());
                provider.setValue(bifrost);
                var gateway = (TextField) account.lookup("#account-bifrost-base-url");
                var save = (Button) account.lookup("#account-provider-save");
                gateway.setText("https://other.example/openai/v1");
                save.fire();
                assertEquals(openai, credentials.activeProvider());
                assertEquals(savedBase, credentials.current(bifrost).baseUrl());
                gateway.setText(savedBase);
                save.fire();
                assertEquals(bifrost, credentials.activeProvider());
            }
            return null;
        });
    }

    @Test
    void bifrostModelAliasesRejectEmptySegmentsAndOversizedIds() {
        var credentials = new WorkModeCredentials();
        var bifrost = WorkModeCredentials.Provider.BIFROST;
        assertThrows(IllegalArgumentException.class, () -> credentials.set(bifrost, "key", "fabric//model"));
        assertThrows(IllegalArgumentException.class, () -> credentials.set(bifrost, "key", "a/" + "b".repeat(127)));
        assertThrows(IllegalArgumentException.class,
                () -> credentials.set(WorkModeCredentials.Provider.OPENAI, "key", "fabric/model"));
        assertThrows(IllegalArgumentException.class,
                () -> credentials.set(bifrost, "key", "model", "http://gateway.example"));
        assertThrows(IllegalArgumentException.class,
                () -> credentials.set(bifrost, "key", "model", "https://secret@gateway.example"));
    }

    @Test
    void accountSettingsShowTheBifrostHostWithoutSendingTheProviderKey() throws Exception {
        var received = new AtomicReference<List<String>>();
        String token = "fixture-local-access-token-for-work-mode";
        HttpServer server = server();
        server.createContext("/work/bifrost", exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                received.set(List.of(exchange.getRequestMethod(), headers.getFirst("X-Sylph-Work-Token"),
                        Boolean.toString(headers.containsKey("Authorization"))));
                exchange.getResponseHeaders().set("X-Sylph-Bifrost-Host", "gateway.example:8443");
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        var controller = FxTestSupport.onFxThread(() -> new AccountController(null, uri -> { }));
        try {
            var scene = FxTestSupport.onFxThread(() -> {
                var credentials = new WorkModeCredentials();
                credentials.set(WorkModeCredentials.Provider.BIFROST, "fixture-key", "fabric/model");
                var stream = new WorkModeStream(endpoint(server).resolve("/work/bifrost"), token);
                var account = new AccountPage(controller, () -> { }, credentials, stream);
                var result = new Scene(account, 650, 550);
                account.applyCss();
                account.layout();
                return result;
            });
            try {
                FxTestSupport.await(() -> "Server gateway at gateway.example:8443. Leave the URL blank to use it."
                        .equals(((Label) scene.lookup("#account-bifrost-host")).getText()));
                assertEquals(List.of("GET", token, "false"), received.get());
            } finally {
                FxTestSupport.onFxThread(() -> {
                    ((AccountPage) scene.getRoot()).close();
                    return null;
                });
            }
        } finally {
            FxTestSupport.onFxThread(() -> {
                controller.close();
                return null;
            });
            server.stop(0);
        }
    }

    @Test
    void answersFollowUpWhileTheMainStreamIsStillOpenAndPlaybackIsPaused() throws Exception {
        var posted = new AtomicReference<String>();
        var followUp = new AtomicReference<String>();
        CountDownLatch sendRest = new CountDownLatch(1);
        HttpServer server = server();
        var workers = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(workers);
        server.createContext("/work/fixture", exchange -> {
            try (exchange) {
                String prompt = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, 0);
                var body = exchange.getResponseBody();
                if (prompt.contains("What does this line do?")) {
                    followUp.set(prompt);
                    String reply = line(1, "").replace("Example", "It initializes result to three.");
                    body.write((reply + "{\"type\":\"done\"}\n").getBytes(StandardCharsets.UTF_8));
                    return;
                }
                posted.set(prompt);
                body.write(line(1, "int result = 3;").getBytes(StandardCharsets.UTF_8));
                body.flush();
                try {
                    if (sendRest.await(5, TimeUnit.SECONDS)) {
                        body.write((line(2, "result++;") + "{\"type\":\"done\"}\n").getBytes(StandardCharsets.UTF_8));
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        server.start();
        Scene scene = FxTestSupport.onFxThread(() -> new Scene(
                new WorkModePage(() -> { }, endpoint(server) + "/fixture"), 650, 450));
        try {
            FxTestSupport.onFxThread(() -> {
                scene.getRoot().applyCss();
                scene.getRoot().layout();
                var effort = (MenuButton) scene.lookup("#work-mode-effort");
                assertEquals("Effort · Medium", effort.getText());
                effort.getItems().stream().filter(item -> item.getText().equals("High")).findFirst()
                        .orElseThrow().fire();
                assertEquals("Effort · High", effort.getText());
                ((TextField) scene.lookup("#work-mode-prompt")).setText("Add one");
                ((Button) scene.lookup("#work-mode-submit")).fire();
                return null;
            });
            FxTestSupport.await(() -> scene.lookup("#work-mode-line-1") != null);
            FxTestSupport.onFxThread(() -> {
                assertEquals("Explain key decisions and important edge cases.\n\nAdd one",
                        JsonParser.parseString(posted.get()).getAsJsonObject().get("prompt").getAsString());
                ((Button) scene.lookup("#work-mode-line-1")).fire();
                assertEquals("Resume", ((ToggleButton) scene.lookup("#work-mode-pause")).getText());
                var question = (TextField) scene.lookup("#work-mode-question");
                question.setText("What does this line do?");
                ((Button) scene.lookup("#work-mode-ask")).fire();
                return null;
            });
            FxTestSupport.await(() -> "It initializes result to three."
                    .equals(((Label) scene.lookup("#work-mode-answer")).getText()));
            String prompt = JsonParser.parseString(followUp.get()).getAsJsonObject().get("prompt").getAsString();
            var context = JsonParser.parseString(prompt.substring(prompt.indexOf('{'))).getAsJsonObject();
            assertEquals("int result = 3;", context.get("code").getAsString());
            assertEquals("What does this line do?", context.get("question").getAsString());
            sendRest.countDown();
            FxTestSupport.await(() -> "Response received.".equals(((Label) scene.lookup(".work-mode-hint")).getText()));
            FxTestSupport.onFxThread(() -> {
                assertNull(scene.lookup("#work-mode-line-2"));
                assertEquals("It initializes result to three.", ((Label) scene.lookup("#work-mode-answer")).getText());
                ((ToggleButton) scene.lookup("#work-mode-pause")).fire();
                return null;
            });
            FxTestSupport.await(() -> scene.lookup("#work-mode-pause").isDisabled());
            FxTestSupport.onFxThread(() -> {
                assertTrue(scene.lookup("#work-mode-line-2").getAccessibleText().contains("result++;"));
                assertNull(scene.lookup("#work-mode-line-3"));
                return null;
            });
        } finally {
            sendRest.countDown();
            FxTestSupport.onFxThread(() -> {
                ((WorkModePage) scene.getRoot()).close();
                return null;
            });
            server.stop(0);
            workers.close();
        }
    }

    @Test
    void sendsLocalAccessTokenOnlyToBundledRoutes() throws IOException {
        String token = "fixture-access-token-for-work-mode";
        HttpServer server = server();
        var headers = new ArrayList<String>();
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                String header = exchange.getRequestHeaders().getFirst("X-Sylph-Work-Token");
                synchronized (headers) {
                    headers.add(header);
                }
                if (exchange.getRequestURI().getPath().equals("/work") && !token.equals(header)) {
                    exchange.getResponseHeaders().set("WWW-Authenticate", "SylphLocal");
                    exchange.sendResponseHeaders(401, -1);
                } else {
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().write("{\"type\":\"done\"}\n".getBytes(StandardCharsets.UTF_8));
                }
            }
        });
        server.start();
        try {
            var denied = new WorkModeStream(endpoint(server), null);
            assertThrows(WorkModeStream.LocalAccessDenied.class, () -> denied.read("prompt", line -> { }));
            new WorkModeStream(endpoint(server), token).read("prompt", line -> { });
            new WorkModeStream(endpoint(server).resolve("/custom"), token).read("prompt", line -> { });
            synchronized (headers) {
                assertEquals(java.util.Arrays.asList(null, token, null), headers);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void reportsCapacityResponsesAsBusy() throws IOException {
        HttpServer server = server();
        server.createContext("/work", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(429, -1);
            }
        });
        server.start();
        try {
            var stream = new WorkModeStream(endpoint(server));
            assertThrows(WorkModeStream.Busy.class, () -> stream.read("prompt", line -> { }));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void bifrostStreamReportsOnlyRecognizedGatewayErrors() throws IOException {
        var response = new AtomicReference<>("");
        HttpServer server = server();
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var stream = new WorkModeStream(endpoint(server).resolve("/work/bifrost"));
            var unexpectedRoute = new WorkModeStream(endpoint(server));
            var errors = java.util.Map.of(
                    "invalid_key", "Bifrost rejected the key. Check it in Account Settings.",
                    "access_denied", "Bifrost denied access. Check the key’s permissions and model ID.",
                    "usage_limit", "Bifrost reported a usage limit. Check your quota or try again later.",
                    "internal gateway details", "Bifrost could not complete the request.");
            for (var error : errors.entrySet()) {
                response.set("{\"type\":\"error\",\"error\":\"" + error.getKey() + "\"}\n");
                var rejected = assertThrows(WorkModeStream.BifrostRejected.class,
                        () -> stream.answer("prompt", null));
                assertEquals(error.getValue(), rejected.getMessage());
                var ignored = assertThrows(IOException.class, () -> unexpectedRoute.read("prompt", line -> { }));
                assertEquals("Work Mode server sent an invalid code line.", ignored.getMessage());
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsTruncatedResponsesAndOutOfOrderLines() throws IOException {
        var response = new AtomicReference<>(line(1, "int x = 0;"));
        HttpServer server = server();
        server.createContext("/work", exchange -> {
            try (exchange) {
                byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var stream = new WorkModeStream(endpoint(server));
            List<WorkModeReveal.Line> seen = new ArrayList<>();
            assertThrows(IOException.class, () -> stream.read("prompt", seen::add));
            assertEquals(1, seen.size());
            response.set(line(2, "int x = 0;") + "{\"type\":\"done\"}\n");
            seen.clear();
            assertThrows(IOException.class, () -> stream.read("prompt", seen::add));
            assertTrue(seen.isEmpty());
        } finally {
            server.stop(0);
        }
    }

    private static HttpServer server() throws IOException {
        return HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    }

    private static URI endpoint(HttpServer server) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/work");
    }

    private static String line(int number, String code) {
        return "{\"type\":\"line\",\"line\":%d,\"code\":\"%s\",\"explanation\":\"Example\"}\n"
                .formatted(number, code);
    }
}

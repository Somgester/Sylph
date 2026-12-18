package dev.somgester.sylph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EditorAppTest {

    @BeforeAll
    static void initJavaFxToolkit() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        try {
            Platform.startup(latch::countDown);
        } catch (IllegalStateException alreadyStarted) {
            latch.countDown();
        }
        boolean initialized = latch.await(5, TimeUnit.SECONDS);
        assertTrue(initialized, "Timed out while initializing JavaFX toolkit");
    }

    @Test
    void startupOpensCurrentDirectoryOnlyWhenRequested(@TempDir Path tempDir) throws Exception {
        Path currentDirectory = Path.of(".").toRealPath();
        onFxThread(() -> {
            var app = new EditorApp();
            var settings = new AppSettings(new AppSettingsTest.MemoryStore(new AppSettings.Values(true, false, 2)));
            var scene = app.createScene(new Stage(), settings);
            var sidebar = (Sidebar) scene.getRoot().lookup("#sidebar");
            var status = (Label) scene.getRoot().lookup("#status");
            try {
                app.openStartup(List.of());
                assertNotNull(scene.lookup("#startup-mode-page"));
                assertNull(sidebar.getRootDirectory());
                ((Button) scene.lookup("#startup-manual")).fire();
                assertNull(scene.lookup("#startup-mode-page"));
                assertNotNull(scene.lookup("#terminal-workspace"));
                assertEquals("Ready", status.getText());

                app.openStartup(List.of(tempDir.resolve("missing folder").toString()));
                assertNull(sidebar.getRootDirectory());
                assertTrue(status.getText().startsWith("Could not open folder: "));

                app.openStartup(List.of("."));
                assertEquals(currentDirectory, sidebar.getRootDirectory());
                assertNull(scene.lookup("#startup-mode-page"));
            } finally {
                app.closeResources();
            }
            return null;
        });
    }

    @Test
    void startupWorkModeOpensPromptWithoutSubmittingIt() throws Exception {
        onFxThread(() -> {
            var app = new EditorApp();
            var settings = new AppSettings(new AppSettingsTest.MemoryStore(new AppSettings.Values(false, false, 2)));
            var scene = app.createScene(new Stage(), settings);
            try {
                app.openStartup(List.of());
                ((Button) scene.lookup("#startup-work-mode")).fire();
                assertNotNull(scene.lookup("#work-mode-prompt"));
                assertTrue(scene.lookup("#work-mode-pause").isDisabled());
                ((Button) scene.lookup("#work-mode-back")).fire();
                assertNotNull(scene.lookup("#terminal-workspace"));
                assertNull(scene.lookup("#startup-mode-page"));
            } finally {
                app.closeResources();
            }
            return null;
        });
    }

    @Test
    void choosingAStartupModeStopsTheSpokenGreeting() throws Exception {
        var greeting = new AtomicReference<String>();
        var speaking = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var app = new EditorApp();
        Scene scene = onFxThread(() -> {
            var settings = new AppSettings(new AppSettingsTest.MemoryStore(new AppSettings.Values(false, false, 2)));
            var startupScene = app.createScene(new Stage(), settings);
            app.openStartup(List.of());
            var startup = (StartupModePage) startupScene.lookup("#startup-mode-page");
            startup.playGreeting(text -> {
                greeting.set(text);
                speaking.countDown();
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException interrupted) {
                    cancelled.countDown();
                    throw interrupted;
                }
            });
            return startupScene;
        });
        try {
            assertTrue(speaking.await(3, TimeUnit.SECONDS));
            assertTrue(greeting.get().contains("Welcome to Sylph."));
            onFxThread(() -> {
                assertTrue(scene.lookup("#startup-stop-greeting").isVisible());
                ((Button) scene.lookup("#startup-manual")).fire();
                assertNull(scene.lookup("#startup-mode-page"));
                return null;
            });
            assertTrue(cancelled.await(3, TimeUnit.SECONDS));
        } finally {
            onFxThread(() -> {
                app.closeResources();
                return null;
            });
        }
    }

    @ParameterizedTest
    @CsvSource({
        "Take me to Work Mode., work",
        "I’ll code manually., manual",
        "Work mode or manual mode., none",
        "Please don't open Work Mode., none"
    })
    void startupVoiceChoosesOnlyAClearMode(String transcript, String expected) throws Exception {
        var selection = new AtomicReference<>("none");
        StartupModePage page = onFxThread(() -> new StartupModePage(
                () -> selection.set("manual"), () -> selection.set("work"), (stop, processing) -> transcript));
        try {
            onFxThread(() -> {
                ((Button) page.lookup("#startup-voice")).fire();
                return null;
            });
            FxTestSupport.await(() -> ((Button) page.lookup("#startup-voice")).getText().equals("Talk"));
            assertEquals(expected, selection.get());
        } finally {
            onFxThread(() -> {
                page.close();
                return null;
            });
        }
    }

    @Test
    void startupListensAutomaticallyAfterTheGreeting() throws Exception {
        var selected = new AtomicReference<>("");
        var greetingFinished = new CountDownLatch(1);
        var page = onFxThread(() -> {
            var startup = new StartupModePage(() -> selected.set("manual"), () -> selected.set("work"),
                    (stop, processing) -> {
                        assertEquals(0, greetingFinished.getCount());
                        return "Take me to Work Mode.";
                    });
            startup.playGreeting(text -> greetingFinished.countDown());
            return startup;
        });
        try {
            FxTestSupport.await(() -> selected.get().equals("work"));
        } finally {
            onFxThread(() -> {
                page.close();
                return null;
            });
        }
    }

    @Test
    void applyThemeUsesDarkStylesheetWhenRequested() throws Exception {
        EditorApp app = new EditorApp();
        String stylesheet = onFxThread(() -> {
            Scene scene = new Scene(new BorderPane());
            invokeApplyTheme(app, scene, true);
            assertEquals(4, scene.getStylesheets().size());
            return scene.getStylesheets().getFirst();
        });

        assertNotNull(stylesheet);
        assertTrue(stylesheet.contains("/styles/dark.css"));
    }

    @Test
    void applyThemeUsesLightStylesheetWhenRequested() throws Exception {
        EditorApp app = new EditorApp();
        String stylesheet = onFxThread(() -> {
            Scene scene = new Scene(new BorderPane());
            invokeApplyTheme(app, scene, false);
            assertEquals(4, scene.getStylesheets().size());
            return scene.getStylesheets().getFirst();
        });

        assertNotNull(stylesheet);
        assertTrue(stylesheet.contains("/styles/light.css"));
        assertFalse(stylesheet.contains("/styles/dark.css"));
    }

    private static void invokeApplyTheme(EditorApp app, Scene scene, boolean dark) throws Exception {
        Method method = EditorApp.class.getDeclaredMethod("applyTheme", Scene.class, boolean.class);
        method.setAccessible(true);
        method.invoke(app, scene, dark);
    }

    private static <T> T onFxThread(Callable<T> callable) throws Exception {
        FutureTask<T> task = new FutureTask<>(callable);
        Platform.runLater(task);
        return task.get(5, TimeUnit.SECONDS);
    }
}

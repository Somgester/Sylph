package dev.somgester.sylph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.DialogPane;
import javafx.scene.control.ListView;
import javafx.scene.control.ListCell;
import javafx.scene.control.TextField;
import javafx.scene.control.TextArea;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import org.fxmisc.richtext.CodeArea;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class CommandPaletteTest {

    private static final class ScriptedApp extends EditorApp {
        private File choice;

        private KiroSessions.Loader sessionLoader = () -> new KiroSessions.Listing(List.of(), true);

        private final AtomicInteger sessionLoads = new AtomicInteger();

        @Override
        KiroSessions.Listing loadKiroSessions() throws IOException, InterruptedException {
            assertFalse(Platform.isFxApplicationThread());
            sessionLoads.incrementAndGet();
            return sessionLoader.load();
        }

        @Override
        File chooseOpenFile() {
            return choice;
        }

        @Override
        void showFileError(Throwable error) {
            throw new AssertionError(error);
        }
    }

    @TempDir
    Path directory;

    private ScriptedApp app;

    private Stage stage;

    private AppSettings settings;

    private Throwable dialogFailure;

    @BeforeAll
    static void initialize() throws InterruptedException {
        FxTestSupport.initialize();
    }

    @AfterEach
    void close() throws Exception {
        FxTestSupport.onFxThread(() -> {
            if (app != null) {
                app.closeResources();
                stage.hide();
            }
            return null;
        });
    }

    @Test
    void planModeDraftsAnEditablePlanAndPreservesTheOpenDocument() throws Exception {
        create();
        FxTestSupport.onFxThread(() -> {
            var scene = stage.getScene();
            editor().replaceText("unsaved edit");
            var sidebar = (Sidebar) scene.lookup("#sidebar");
            app.openFolder(directory, sidebar, (Label) scene.lookup("#status"));
            EditorShortcutsTest.press(scene, KeyCode.P, true, false, true);
            query().setText(">plan mode");
            assertEquals(1, results().getItems().size());
            key(KeyCode.ENTER);
            var draft = (Button) scene.lookup("#plan-mode-draft");
            assertTrue(draft.isDisabled());
            ((TextField) scene.lookup("#plan-mode-goal")).setText("Improve keyboard navigation");
            ((TextField) scene.lookup("#plan-mode-done")).setText("Tab reaches every control");
            draft.fire();
            var plan = (TextArea) scene.lookup("#plan-mode-output");
            assertTrue(plan.getText().startsWith("# Improve keyboard navigation"));
            assertTrue(plan.getText().contains("Workspace: " + directory.getFileName()));
            assertTrue(plan.getText().contains("## Success criteria\nTab reaches every control"));
            assertTrue(plan.isEditable());
            EditorShortcutsTest.press(scene, KeyCode.ESCAPE, false, false, false);
            assertEquals("unsaved edit", editor().getText());
            return null;
        });
    }

    @Test
    void planModeCarriesFeasibilityNotesIntoTheDraft() throws Exception {
        create();
        FxTestSupport.onFxThread(() -> {
            var scene = stage.getScene();
            EditorShortcutsTest.press(scene, KeyCode.P, false, true, true);
            ((TextField) scene.lookup("#plan-mode-goal")).setText("Edit keyboard shortcuts");
            ToggleButton feasibility = (ToggleButton) scene.lookup("#plan-mode-show-feasibility");
            feasibility.fire();
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            TextArea evidence = (TextArea) scene.lookup("#plan-mode-evidence");
            TextArea blockers = (TextArea) scene.lookup("#plan-mode-blockers");
            TextArea questions = (TextArea) scene.lookup("#plan-mode-questions");
            Label guidance = (Label) scene.lookup("#plan-mode-feasibility-guidance");
            assertTrue(guidance.getText().contains("success criteria"));
            evidence.setText("Settings already lists the current shortcuts.");
            questions.setText("How should users reset a shortcut?");
            assertTrue(guidance.getText().contains("scope or approach"));
            blockers.setText("Check reserved OS keys.");
            assertTrue(guidance.getText().contains("clear the blockers"));

            ToggleButton sources = (ToggleButton) scene.lookup("#plan-mode-show-sources");
            sources.fire();
            assertFalse(feasibility.isSelected());
            feasibility.fire();
            assertFalse(sources.isSelected());
            assertEquals("Check reserved OS keys.", blockers.getText());
            ((Button) scene.lookup("#plan-mode-draft")).fire();
            TextArea plan = (TextArea) scene.lookup("#plan-mode-output");
            assertTrue(plan.isVisible());
            assertTrue(plan.getText().contains("### Evidence\nSettings already lists the current shortcuts."));
            assertTrue(plan.getText().contains("### Blockers\nCheck reserved OS keys."));
            assertTrue(plan.getText().contains("### Open questions\nHow should users reset a shortcut?"));
            return null;
        });
    }

    @Test
    void planModeDraftUsesOnlyTheSourcesTheUserAdds() throws Exception {
        Path settings = Files.createDirectory(directory.resolve("settings"));
        Path docs = Files.createDirectory(directory.resolve("docs"));
        Path source = Files.writeString(settings.resolve("Shortcuts.md"), "file contents");
        Path other = Files.writeString(docs.resolve("Shortcuts.md"), "other file contents");
        String url = "https://example.com/shortcuts";
        create();
        var scene = stage.getScene();
        FxTestSupport.onFxThread(() -> {
            app.openFolder(directory, (Sidebar) scene.lookup("#sidebar"), (Label) scene.lookup("#status"));
            EditorShortcutsTest.press(scene, KeyCode.P, false, true, true);
            ((TextField) scene.lookup("#plan-mode-goal")).setText("Document keyboard shortcuts");
            ((ToggleButton) scene.lookup("#plan-mode-show-sources")).fire();
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            ((TextField) scene.lookup("#plan-mode-source-query")).setText("shortcuts");
            ((Button) scene.lookup("#plan-mode-find-sources")).fire();
            return null;
        });
        FxTestSupport.await(() -> ((ListView<?>) scene.lookup("#plan-mode-source-matches")).getItems().size() == 2);
        FxTestSupport.onFxThread(() -> {
            ListView<?> matches = (ListView<?>) scene.lookup("#plan-mode-source-matches");
            matches.getSelectionModel().select(matches.getItems().indexOf(directory.relativize(source).toString()));
            ((Button) scene.lookup("#plan-mode-add-files")).fire();
            ((TextField) scene.lookup("#plan-mode-source-query")).setText("unmatched");
            ((Button) scene.lookup("#plan-mode-find-sources")).fire();
            return null;
        });
        FxTestSupport.await(() -> ((Label) scene.lookup("#plan-mode-source-status")).getText()
                .equals("No matching paths found."));
        FxTestSupport.onFxThread(() -> {
            TextField link = (TextField) scene.lookup("#plan-mode-source-link");
            Button addLink = (Button) scene.lookup("#plan-mode-add-link");
            ListView<?> chosen = (ListView<?>) scene.lookup("#plan-mode-chosen-sources");
            link.setText("file:///tmp/local.txt");
            addLink.fire();
            assertEquals(1, chosen.getItems().size());
            link.setText(url);
            addLink.fire();
            link.setText(url);
            addLink.fire();
            assertEquals(List.of(directory.relativize(source).toString(), url), chosen.getItems());
            Button draft = (Button) scene.lookup("#plan-mode-draft");
            draft.fire();
            TextArea plan = (TextArea) scene.lookup("#plan-mode-output");
            assertTrue(plan.isVisible());
            assertTrue(plan.getText().contains("## Sources\n- " + directory.relativize(source) + "\n- " + url));
            assertFalse(plan.getText().contains(directory.relativize(other).toString()));
            assertFalse(plan.getText().contains("file contents"));
            ((ToggleButton) scene.lookup("#plan-mode-show-sources")).fire();
            chosen.getSelectionModel().select(1);
            ((Button) scene.lookup("#plan-mode-remove-source")).fire();
            draft.fire();
            assertFalse(plan.getText().contains(url));
            return null;
        });
    }

    @Test
    void workModePromptRevealsInputSpecificCodeAndExplanation() throws Exception {
        create();
        FxTestSupport.onFxThread(() -> {
            var scene = stage.getScene();
            EditorShortcutsTest.press(scene, KeyCode.W, false, true, true);
            var prompt = (TextField) scene.lookup("#work-mode-prompt");
            var submit = (Button) scene.lookup("#work-mode-submit");
            prompt.setText("unsupported");
            submit.fire();
            assertTrue(((Label) scene.lookup(".work-mode-hint")).getText().contains("whole numbers"));
            assertTrue(scene.lookup("#work-mode-pause").isDisabled());
            prompt.setText("Add 007 and -2");
            submit.fire();
            assertFalse(scene.lookup("#work-mode-pause").isDisabled());
            return null;
        });
        FxTestSupport.await(() -> stage.getScene().lookup("#work-mode-pause").isDisabled());
        FxTestSupport.onFxThread(() -> {
            var scene = stage.getScene();
            assertTrue(scene.lookup("#work-mode-line-1").getAccessibleText().contains("int first = 7;"));
            assertTrue(scene.lookup("#work-mode-line-2").getAccessibleText().contains("int second = -2;"));
            ((Button) scene.lookup("#work-mode-line-3")).fire();
            assertEquals("Add the two numbers. The result is 5.",
                    ((Label) scene.lookup("#work-mode-explanation")).getText());
            return null;
        });
    }

    @Test
    void workModeThoughtCloudPausesPlaybackUntilExplicitResume() throws Exception {
        create();
        FxTestSupport.onFxThread(() -> {
            var scene = stage.getScene();
            EditorShortcutsTest.press(scene, KeyCode.W, false, true, true);
            ((Button) scene.lookup("#work-mode-play")).fire();
            return null;
        });
        FxTestSupport.await(() -> {
            var first = (Button) stage.getScene().lookup("#work-mode-line-1");
            if (first == null) {
                return false;
            }
            first.fire();
            return true;
        });
        CountDownLatch elapsed = new CountDownLatch(1);
        FxTestSupport.onFxThread(() -> {
            var scene = stage.getScene();
            assertEquals("Resume", ((ToggleButton) scene.lookup("#work-mode-pause")).getText());
            assertTrue(scene.lookup("#work-mode-annotation").isVisible());
            EditorShortcutsTest.press(scene, KeyCode.ESCAPE, false, false, false);
            assertNull(scene.lookup("#work-mode-annotation"));
            var wait = new PauseTransition(Duration.millis(750));
            wait.setOnFinished(event -> elapsed.countDown());
            wait.play();
            return null;
        });
        assertTrue(elapsed.await(5, TimeUnit.SECONDS));
        FxTestSupport.onFxThread(() -> {
            var scene = stage.getScene();
            assertEquals(1, ((VBox) scene.lookup("#work-mode-code")).getChildren().size());
            ((Button) scene.lookup("#work-mode-line-1")).fire();
            ((ToggleButton) scene.lookup("#work-mode-pause")).fire();
            assertNull(scene.lookup("#work-mode-annotation"));
            return null;
        });
        FxTestSupport.await(() -> ((ToggleButton) stage.getScene().lookup("#work-mode-pause")).isDisabled());
        assertEquals(3, FxTestSupport.onFxThread(
                () -> ((VBox) stage.getScene().lookup("#work-mode-code")).getChildren().size()));
    }

    @Test
    void workModePreviewPlaysExampleAndReturnsToUnsavedEditor() throws Exception {
        create();
        FxTestSupport.onFxThread(() -> {
            editor().replaceText("unsaved edit");
            EditorShortcutsTest.press(stage.getScene(), KeyCode.P, true, false, true);
            query().setText(">work mode");
            assertEquals(1, results().getItems().size());
            key(KeyCode.ENTER);
            var scene = stage.getScene();
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            var code = (VBox) scene.lookup("#work-mode-code");
            assertTrue(code.getChildren().isEmpty());
            assertNull(scene.lookup("#work-mode-annotation"));
            ((Button) scene.lookup("#work-mode-play")).fire();
            var pause = (ToggleButton) scene.lookup("#work-mode-pause");
            pause.fire();
            assertEquals("Resume", pause.getText());
            pause.fire();
            assertEquals("Pause", pause.getText());
            return null;
        });
        FxTestSupport.await(() -> ((ToggleButton) stage.getScene().lookup("#work-mode-pause")).isDisabled());
        FxTestSupport.onFxThread(() -> {
            var scene = stage.getScene();
            assertEquals(3, ((VBox) scene.lookup("#work-mode-code")).getChildren().size());
            var first = (Button) scene.lookup("#work-mode-line-1");
            var third = (Button) scene.lookup("#work-mode-line-3");
            var explaining = PseudoClass.getPseudoClass("explaining");
            first.fire();
            assertTrue(first.getPseudoClassStates().contains(explaining));
            assertEquals("Store the price of one item.", ((Label) scene.lookup("#work-mode-explanation")).getText());
            assertSame(first.getParent(), scene.lookup("#work-mode-annotation").getParent());
            third.fire();
            assertFalse(first.getPseudoClassStates().contains(explaining));
            assertTrue(third.getPseudoClassStates().contains(explaining));
            var explanation = (Label) scene.lookup("#work-mode-explanation");
            assertEquals("Multiply to find the total price.", explanation.getText());
            for (boolean dark : new boolean[] {true, false}) {
                settings.darkThemeProperty().set(dark);
                scene.getRoot().applyCss();
                scene.getRoot().layout();
                assertEquals(Color.web(dark ? "#06b6d4" : "#a9583e"),
                        third.getBorder().getStrokes().getFirst().getTopStroke());
                var cloud = (javafx.scene.layout.Region) scene.lookup(".work-mode-cloud");
                assertTrue(cloud.getShape() != null);
                assertTrue(cloud.getWidth() > explanation.getWidth());
            }
            EditorShortcutsTest.press(scene, KeyCode.ESCAPE, false, false, false);
            assertNull(scene.lookup("#work-mode-annotation"));
            assertFalse(third.getPseudoClassStates().contains(explaining));
            assertTrue(scene.lookup("#work-mode-page").isVisible());
            ((Button) scene.lookup("#work-mode-back")).fire();
            assertEquals("unsaved edit", editor().getText());
            return null;
        });
    }

    @Test
    void toolbarEntryIsCenteredWithoutOverlappingActionsInBothThemesAndWindowSizes() throws Exception {
        create();
        FxTestSupport.onFxThread(() -> {
            for (boolean dark : new boolean[] {true, false}) {
                settings.darkThemeProperty().set(dark);
                for (int width : new int[] {640, 1100}) {
                    stage.setWidth(width);
                    var root = stage.getScene().getRoot();
                    root.resize(width, 700);
                    root.applyCss();
                    root.layout();
                    var toolbar = root.lookup("#toolbar");
                    var entry = root.lookup("#open-palette");
                    var bounds = entry.localToScene(entry.getBoundsInLocal());
                    var toolbarBounds = toolbar.localToScene(toolbar.getBoundsInLocal());
                    assertEquals((toolbarBounds.getMinX() + toolbarBounds.getMaxX()) / 2,
                            (bounds.getMinX() + bounds.getMaxX()) / 2, 1);
                    assertTrue(bounds.getWidth() > 60);
                    assertTrue(root.lookup("#save-file").localToScene(
                            root.lookup("#save-file").getBoundsInLocal()).getMaxX() < bounds.getMinX());
                    assertTrue(bounds.getMaxX() < root.lookup("#toggle-sidebar").localToScene(
                            root.lookup("#toggle-sidebar").getBoundsInLocal()).getMinX());
                }
            }
            ((Button) stage.getScene().lookup("#open-palette")).fire();
            assertTrue(palette().isVisible());
            assertEquals("", query().getText());
            key(KeyCode.ESCAPE);
            assertFalse(palette().isVisible());
            return null;
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void openByNameShowsPathsWhileTypingAndRequiresADuplicateSelection(boolean commandMode) throws Exception {
        Files.writeString(directory.resolve("Read me.md"), "root file");
        Path nested = Files.createDirectory(directory.resolve("notes"));
        Files.writeString(nested.resolve("Read me.md"), "nested file");
        Files.writeString(nested.resolve("old Read me.md"), "partial match");
        Files.writeString(nested.resolve("Read notes.txt"), "other file");
        create();
        FxTestSupport.onFxThread(() -> {
            var scene = stage.getScene();
            app.openFolder(directory, (Sidebar) scene.lookup("#sidebar"), (Label) scene.lookup("#status"));
            EditorShortcutsTest.press(scene, KeyCode.P, commandMode, false, true);
            query().appendText("open read");
            return null;
        });
        FxTestSupport.await(() -> results().getItems().size() == 3);
        FxTestSupport.onFxThread(() -> {
            assertTrue(palette().isVisible());
            assertTrue(results().isVisible());
            query().appendText(" me.md");
            return null;
        });
        FxTestSupport.await(() -> results().getItems().size() == 2);
        FxTestSupport.onFxThread(() -> {
            assertEquals(-1, results().getSelectionModel().getSelectedIndex());
            key(KeyCode.ENTER);
            assertTrue(palette().isVisible());
            results().getSelectionModel().select(0);
            key(KeyCode.ENTER);
            return null;
        });
        FxTestSupport.await(() -> editor().getText().equals("nested file"));
    }

    @Test
    void fileSearchOpensNestedFileAndLatestQueryWins() throws Exception {
        Path nested = Files.createDirectories(directory.resolve("src"));
        Path selected = Files.writeString(nested.resolve("hello.py"), "print('hello')");
        Files.writeString(directory.resolve("other.txt"), "other");
        create();
        FxTestSupport.onFxThread(() -> {
            var sidebar = (Sidebar) stage.getScene().lookup("#sidebar");
            app.openFolder(directory, sidebar, (javafx.scene.control.Label) stage.getScene().lookup("#status"));
            return null;
        });
        FxTestSupport.await(() -> ((Sidebar) stage.getScene().lookup("#sidebar")).getRootDirectory() != null);
        FxTestSupport.onFxThread(() -> {
            EditorShortcutsTest.press(stage.getScene(), KeyCode.P, false, false, true);
            query().setText("other");
            query().setText("SRC hello");
            return null;
        });
        FxTestSupport.await(() -> results().getItems().size() == 1);
        FxTestSupport.onFxThread(() -> {
            key(KeyCode.ENTER);
            return null;
        });
        FxTestSupport.await(() -> editor().getText().equals("print('hello')"));
        assertTrue(FxTestSupport.onFxThread(() -> stage.getTitle().contains(selected.getFileName().toString())));
        assertFalse(FxTestSupport.onFxThread(() -> palette().isVisible()));
    }

    @Test
    void commandSearchFiltersWordsAndEscapePreservesEditorAndFocus() throws Exception {
        create();
        FxTestSupport.onFxThread(() -> {
            editor().replaceText("keep these edits");
            editor().requestFocus();
            EditorShortcutsTest.press(stage.getScene(), KeyCode.P, true, false, true);
            query().setText(">toggle auto");
            assertEquals(1, results().getItems().size());
            key(KeyCode.ENTER);
            assertTrue(settings.autoSaveProperty().get());
            assertEquals("keep these edits", editor().getText());
            EditorShortcutsTest.press(stage.getScene(), KeyCode.P, true, false, true);
            key(KeyCode.ESCAPE);
            assertSame(editor(), stage.getScene().getFocusOwner());
            assertEquals("keep these edits", editor().getText());
            return null;
        });
    }

    @Test
    void searchingKeepsRowsVisibleAndSelectionStableButCannotActivateStaleResults() throws Exception {
        Files.writeString(directory.resolve("first.txt"), "first");
        Files.writeString(directory.resolve("second.txt"), "second");
        create();
        FxTestSupport.onFxThread(() -> {
            var sidebar = (Sidebar) stage.getScene().lookup("#sidebar");
            app.openFolder(directory, sidebar, (javafx.scene.control.Label) stage.getScene().lookup("#status"));
            EditorShortcutsTest.press(stage.getScene(), KeyCode.P, false, false, true);
            return null;
        });
        FxTestSupport.await(() -> results().getItems().size() == 2 && !searching());
        int[] emptyUpdates = {0};
        var originalList = FxTestSupport.onFxThread(() -> results());
        FxTestSupport.onFxThread(() -> {
            results().getItems().addListener((javafx.collections.ListChangeListener<Object>) change -> {
                if (change.getList().isEmpty()) {
                    emptyUpdates[0]++;
                }
            });
            results().getSelectionModel().select(1);
            query().setText(".TXT");
            assertEquals(2, results().getItems().size(), "Keep rows while a new search is pending");
            key(KeyCode.ENTER);
            assertTrue(palette().isVisible(), "Enter must not activate the previous query's selection");
            assertEquals("", editor().getText());
            return null;
        });
        FxTestSupport.await(() -> !searching());
        FxTestSupport.onFxThread(() -> {
            assertSame(originalList, results());
            assertEquals(1, results().getSelectionModel().getSelectedIndex());
            query().selectAll();
            query().replaceSelection("second");
            assertEquals(2, results().getItems().size());
            assertSame(query(), stage.getScene().getFocusOwner());
            assertEquals(query().getLength(), query().getCaretPosition());
            return null;
        });
        FxTestSupport.await(() -> results().getItems().size() == 1 && !searching());
        FxTestSupport.onFxThread(() -> {
            assertEquals(0, emptyUpdates[0], "Matching searches must never publish an empty intermediate list");
            assertTrue(palette().isVisible());
            key(KeyCode.ENTER);
            return null;
        });
        FxTestSupport.await(() -> editor().getText().equals("second"));
    }

    private boolean searching() {
        return ((javafx.scene.control.Label) stage.getScene().lookup("#palette-status")).getText()
                .equals("Searching files…");
    }

    @Test
    void matchingLettersHaveAccentColorInBothThemesForFilesAndCommands() throws Exception {
        Path file = Files.writeString(directory.resolve("café.py"), "hello");
        create();
        open(file, "hello");
        FxTestSupport.onFxThread(() -> {
            EditorShortcutsTest.press(stage.getScene(), KeyCode.P, false, false, true);
            query().setText("CAFÉ");
            return null;
        });
        FxTestSupport.await(() -> results().getItems().size() == 1);
        FxTestSupport.onFxThread(() -> {
            for (boolean dark : new boolean[] {true, false}) {
                settings.darkThemeProperty().set(dark);
                stage.getScene().getRoot().applyCss();
                stage.getScene().getRoot().layout();
                // List layout can create new graphics after the first CSS pass.
                stage.getScene().getRoot().applyCss();
                List<Text> matched = results().lookupAll(".palette-match").stream()
                        .filter(node -> node instanceof Text).map(node -> (Text) node).toList();
                assertEquals("café", matched.stream().map(Text::getText)
                        .collect(java.util.stream.Collectors.joining()));
                for (Text text : matched) {
                    assertEquals(Color.web(dark ? "#06b6d4" : "#a9583e"), text.getFill());
                }
            }
            query().setText(">reload");
            stage.getScene().getRoot().applyCss();
            stage.getScene().getRoot().layout();
            assertEquals("Reload", results().lookupAll(".palette-match").stream()
                    .filter(node -> node instanceof Text).map(node -> ((Text) node).getText())
                    .collect(java.util.stream.Collectors.joining()));
            return null;
        });
    }

    @Test
    void recentFilesAreNewestFirstWithoutAFolderSurviveReloadAndSkipDeletedFiles() throws Exception {
        Path first = Files.writeString(directory.resolve("first.txt"), "first");
        Path second = Files.writeString(directory.resolve("second.txt"), "second");
        create();
        open(first, "first");
        open(second, "second");
        open(first, "first");
        showRecent();
        assertEquals(List.of(first.toString(), second.toString()), labels());
        FxTestSupport.onFxThread(() -> {
            query().setText("second");
            return null;
        });
        FxTestSupport.await(() -> results().getItems().size() == 1);
        FxTestSupport.onFxThread(() -> {
            key(KeyCode.ENTER);
            return null;
        });
        FxTestSupport.await(() -> editor().getText().equals("second")
                && !stage.getScene().lookup("#open-file").isDisabled());
        Scene before = FxTestSupport.onFxThread(() -> stage.getScene());
        FxTestSupport.onFxThread(() -> {
            EditorShortcutsTest.press(stage.getScene(), KeyCode.R, false, true, true);
            return null;
        });
        FxTestSupport.await(() -> stage.getScene() != before && editor() != null && editor().getText().equals("second")
                && !stage.getScene().lookup("#open-file").isDisabled());
        showRecent();
        assertEquals(List.of(second.toString(), first.toString()), labels());
        Files.delete(first);
        FxTestSupport.onFxThread(() -> {
            key(KeyCode.ESCAPE);
            return null;
        });
        showRecent();
        assertEquals(List.of(second.toString()), labels());
    }

    private void open(Path file, String text) throws Exception {
        FxTestSupport.onFxThread(() -> {
            app.choice = file.toFile();
            EditorShortcutsTest.press(stage.getScene(), KeyCode.O, false, false, true);
            return null;
        });
        FxTestSupport.await(() -> editor().getText().equals(text)
                && !stage.getScene().lookup("#open-file").isDisabled());
    }

    private void showRecent() throws Exception {
        FxTestSupport.onFxThread(() -> {
            EditorShortcutsTest.press(stage.getScene(), KeyCode.P, false, false, true);
            return null;
        });
        FxTestSupport.await(() -> !results().getItems().isEmpty()
                && ((javafx.scene.control.Label) stage.getScene().lookup("#palette-status")).getText()
                        .startsWith("Recent files"));
    }

    private List<String> labels() throws Exception {
        return FxTestSupport.onFxThread(() -> {
            stage.getScene().getRoot().applyCss();
            stage.getScene().getRoot().layout();
            return results().lookupAll(".list-cell").stream()
                    .filter(node -> node instanceof ListCell<?> cell && !cell.isEmpty())
                    .map(node -> (ListCell<?>) node).sorted(java.util.Comparator.comparingInt(ListCell::getIndex))
                    .map(ListCell::getAccessibleText).toList();
        });
    }

    @ParameterizedTest
    @EnumSource(value = ButtonBar.ButtonData.class, names = {"NO", "CANCEL_CLOSE", "YES"})
    void reloadHonorsUnsavedDecisionAndRestoresFolderAndFile(ButtonBar.ButtonData decision) throws Exception {
        Path file = Files.writeString(directory.resolve("document.txt"), "original");
        create();
        FxTestSupport.onFxThread(() -> {
            app.choice = file.toFile();
            var sidebar = (Sidebar) stage.getScene().lookup("#sidebar");
            app.openFolder(directory, sidebar, (javafx.scene.control.Label) stage.getScene().lookup("#status"));
            EditorShortcutsTest.press(stage.getScene(), KeyCode.O, false, false, true);
            return null;
        });
        FxTestSupport.await(() -> editor().getText().equals("original")
                && !stage.getScene().lookup("#open-file").isDisabled());
        Scene before = FxTestSupport.onFxThread(() -> stage.getScene());
        javafx.scene.control.RadioButton oldDark = FxTestSupport.onFxThread(() -> {
            EditorShortcutsTest.press(stage.getScene(), KeyCode.COMMA, false, false, true);
            stage.getScene().getRoot().applyCss();
            var control = (javafx.scene.control.RadioButton) stage.getScene().lookup("#theme-dark");
            EditorShortcutsTest.press(stage.getScene(), KeyCode.COMMA, false, false, true);
            return control;
        });
        FxTestSupport.onFxThread(() -> {
            settings.autoSaveProperty().set(true);
            settings.delaySecondsProperty().set(1);
            editor().replaceText("unsaved");
            EditorShortcutsTest.press(stage.getScene(), KeyCode.P, true, false, true);
            query().setText(">reload");
            assertEquals(1, results().getItems().size());
            PauseTransition delay = new PauseTransition(Duration.millis(1200));
            delay.setOnFinished(event -> {
                try {
                    assertEquals("original", read(file));
                } catch (Throwable failure) {
                    dialogFailure = failure;
                } finally {
                    for (Window window : java.util.List.copyOf(Window.getWindows())) {
                        if (window.getScene().getRoot() instanceof DialogPane dialog) {
                            var choice = dialog.getButtonTypes().stream()
                                    .filter(type -> type.getButtonData() == decision).findFirst().orElseThrow();
                            ((Button) dialog.lookupButton(choice)).fire();
                            break;
                        }
                    }
                }
            });
            delay.play();
            key(KeyCode.ENTER);
            return null;
        });
        if (dialogFailure != null) {
            throw new AssertionError(dialogFailure);
        }
        if (decision == ButtonBar.ButtonData.CANCEL_CLOSE) {
            assertSame(before, FxTestSupport.onFxThread(() -> stage.getScene()));
            assertEquals("unsaved", FxTestSupport.onFxThread(() -> editor().getText()));
            assertEquals("original", Files.readString(file));
        } else {
            FxTestSupport.await(() -> stage.getScene() != before
                    && !stage.getScene().lookup("#open-file").isDisabled()
                    && editor().getText().equals(decision == ButtonBar.ButtonData.YES ? "unsaved" : "original"));
            assertNotSame(before, FxTestSupport.onFxThread(() -> stage.getScene()));
            FxTestSupport.await(() -> directory.equals(
                    ((Sidebar) stage.getScene().lookup("#sidebar")).getRootDirectory()));
            assertEquals(decision == ButtonBar.ButtonData.YES ? "unsaved" : "original", Files.readString(file));
            FxTestSupport.onFxThread(() -> {
                settings.darkThemeProperty().set(false);
                assertTrue(stage.getScene().getStylesheets().getFirst().endsWith("light.css"));
                assertTrue(oldDark.isSelected(), "Disposed settings must stop observing the shared preferences");
                return null;
            });
        }
    }

    @Test
    void sessionsButtonLoadsAllWorkspacesAndFiltersWithoutReloadingOrLosingSelection() throws Exception {
        create();
        FxTestSupport.onFxThread(() -> {
            app.sessionLoader = () -> new KiroSessions.Listing(List.of(
                    new KiroSessions.Session("first-id", "Fix colors", directory, Instant.EPOCH),
                    new KiroSessions.Session("second-id", "Fix palette", directory.resolve("other"), Instant.EPOCH),
                    new KiroSessions.Session("third-id", "Review", directory.resolve("third"), Instant.EPOCH)), true);
            ((Button) stage.getScene().lookup("#list-kiro-sessions")).fire();
            return null;
        });
        FxTestSupport.await(() -> results().getItems().size() == 3);
        FxTestSupport.onFxThread(() -> {
            results().getSelectionModel().select(1);
            query().setText("fix");
            assertEquals(2, results().getItems().size());
            assertTrue(results().getSelectionModel().getSelectedItem().toString().contains("second-id"));
            query().setText("colors");
            assertEquals(1, results().getItems().size());
            assertTrue(results().getItems().getFirst().toString().contains("first-id"));
            query().setText("other");
            assertEquals(1, results().getItems().size());
            assertTrue(results().getItems().getFirst().toString().contains("second-id"));
            assertEquals(1, app.sessionLoads.get());
            EditorShortcutsTest.press(stage.getScene(), KeyCode.P, true, false, true);
            assertEquals(">", query().getText());
            assertFalse(results().getItems().getFirst().toString().contains("second-id"));
            return null;
        });
    }

    @Test
    void typingWhileSessionsLoadFiltersTheArrivingListWithoutRestartingTheProcess() throws Exception {
        create();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            FxTestSupport.onFxThread(() -> {
                app.sessionLoader = () -> {
                    started.countDown();
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IOException("Test loader timed out");
                    }
                    return new KiroSessions.Listing(List.of(
                            new KiroSessions.Session("one", "Colors", directory, Instant.EPOCH),
                            new KiroSessions.Session("two", "Other", directory, Instant.EPOCH)), true);
                };
                ((Button) stage.getScene().lookup("#list-kiro-sessions")).fire();
                return null;
            });
            assertTrue(started.await(3, TimeUnit.SECONDS));
            FxTestSupport.onFxThread(() -> {
                query().setText("colors");
                return null;
            });
            release.countDown();
            FxTestSupport.await(() -> results().getItems().size() == 1);
            assertEquals(1, app.sessionLoads.get());
            assertTrue(FxTestSupport.onFxThread(() -> results().getItems().getFirst().toString().contains("one")));
        } finally {
            release.countDown();
        }
    }

    @Test
    void sessionErrorsEmptyListsAndPartialListsHaveDistinctMessagesAndButtonRefreshes() throws Exception {
        create();
        FxTestSupport.onFxThread(() -> {
            app.sessionLoader = () -> { throw new IOException("CLI unavailable"); };
            ((Button) stage.getScene().lookup("#list-kiro-sessions")).fire();
            return null;
        });
        FxTestSupport.await(() -> sessionStatus().contains("CLI unavailable"));
        FxTestSupport.onFxThread(() -> {
            assertTrue(results().getItems().isEmpty());
            app.sessionLoader = () -> new KiroSessions.Listing(List.of(), true);
            ((Button) stage.getScene().lookup("#list-kiro-sessions")).fire();
            return null;
        });
        FxTestSupport.await(() -> sessionStatus().contains("No saved Kiro sessions"));
        FxTestSupport.onFxThread(() -> {
            app.sessionLoader = () -> new KiroSessions.Listing(List.of(
                    new KiroSessions.Session("id", "Available", directory, Instant.EPOCH)), false);
            ((Button) stage.getScene().lookup("#list-kiro-sessions")).fire();
            return null;
        });
        FxTestSupport.await(() -> sessionStatus().contains("Some session stores could not be listed"));
        assertEquals(3, app.sessionLoads.get());
        assertEquals(1, FxTestSupport.onFxThread(() -> results().getItems().size()));
    }

    @Test
    void closingPaletteCancelsSessionListing() throws Exception {
        create();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        FxTestSupport.onFxThread(() -> {
            app.sessionLoader = () -> {
                started.countDown();
                try {
                    new CountDownLatch(1).await(5, TimeUnit.SECONDS);
                    throw new IOException("Expected cancellation");
                } catch (InterruptedException interrupted) {
                    cancelled.countDown();
                    throw interrupted;
                }
            };
            ((Button) stage.getScene().lookup("#list-kiro-sessions")).fire();
            return null;
        });
        assertTrue(started.await(3, TimeUnit.SECONDS));
        FxTestSupport.onFxThread(() -> {
            key(KeyCode.ESCAPE);
            assertFalse(palette().isVisible());
            return null;
        });
        assertTrue(cancelled.await(3, TimeUnit.SECONDS));
    }

    private String sessionStatus() {
        return ((javafx.scene.control.Label) stage.getScene().lookup("#palette-status")).getText();
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (java.io.IOException failure) {
            throw new AssertionError(failure);
        }
    }

    private void create() throws Exception {
        FxTestSupport.onFxThread(() -> {
            app = new ScriptedApp();
            settings = new AppSettings(new AppSettingsTest.MemoryStore(new AppSettings.Values(true, false, 2)));
            stage = new Stage();
            app.createScene(stage, settings);
            EditorShortcutsTest.press(stage.getScene(), KeyCode.N, false, false, true);
            stage.show();
            return null;
        });
    }

    private CommandPalette palette() {
        return (CommandPalette) stage.getScene().lookup("#command-palette");
    }

    private TextField query() {
        return (TextField) stage.getScene().lookup("#palette-query");
    }

    private ListView<?> results() {
        return (ListView<?>) stage.getScene().lookup("#palette-results");
    }

    private CodeArea editor() {
        return app.activeEditor();
    }

    private void key(KeyCode key) {
        query().fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key, false, false, false, false));
    }
}

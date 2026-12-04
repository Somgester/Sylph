package dev.somgester.sylph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javafx.event.Event;
import javafx.event.EventType;
import javafx.geometry.Point3D;
import javafx.scene.AccessibleAction;
import javafx.scene.AccessibleAttribute;
import javafx.scene.AccessibleRole;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.MenuItem;
import javafx.scene.image.WritableImage;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.InputMethodHighlight;
import javafx.scene.input.InputMethodTextRun;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EditorCanvasPreviewTest {

    @TempDir
    Path directory;

    private AppSettings settings;

    private EditorDocument document;

    private StackPane root;

    @BeforeAll
    static void initialize() throws InterruptedException {
        FxTestSupport.initialize();
    }

    @BeforeEach
    void create() throws Exception {
        FxTestSupport.onFxThread(() -> {
            settings = new AppSettings(new AppSettingsTest.MemoryStore(new AppSettings.Values(true, false, 2)));
            document = new EditorDocument(settings);
            document.view.installContextMenu(() -> { });
            root = new StackPane(document.view);
            root.setId("root");
            new Scene(root, 1000, 400);
            root.resize(1000, 400);
            render();
            return null;
        });
    }

    @AfterEach
    void close() throws Exception {
        FxTestSupport.onFxThread(() -> {
            document.close();
            return null;
        });
    }

    @Test
    void canvasRepaintsWhenSyntaxArrivesAndUsesTheCurrentTheme() throws Exception {
        open(Files.writeString(directory.resolve("highlight.java"), "public class Example {}"));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            document.view.area().replaceText("// syntax update");
            render();
            return null;
        });
        FxTestSupport.await(() -> hasColor(canvas(), Color.web("#afbdaf")));
        FxTestSupport.onFxThread(() -> {
            settings.darkThemeProperty().set(false);
            render();
            assertTrue(hasColor(canvas(), Color.web("#4e5e48")));
            return null;
        });
    }

    private static boolean hasColor(EditorCanvas surface, Color color) {
        WritableImage image = surface.snapshot(null, null);
        var pixels = image.getPixelReader();
        for (int y = 0; y < Math.min(surface.lineHeight(), image.getHeight()); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (pixels.getColor(x, y).equals(color)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    void canvasAccessibilitySharesTheDocumentAndRespectsReadOnlyMode() throws Exception {
        open(Files.writeString(directory.resolve("canvas-accessible.txt"), "first\nsecond"));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            EditorCanvas surface = canvas();
            assertEquals(AccessibleRole.TEXT_AREA, surface.getAccessibleRole());
            assertEquals("first\nsecond", surface.queryAccessibleAttribute(AccessibleAttribute.TEXT));
            assertEquals(false, surface.queryAccessibleAttribute(AccessibleAttribute.EDITABLE));
            assertEquals(1, surface.queryAccessibleAttribute(AccessibleAttribute.LINE_FOR_OFFSET, 7));
            assertEquals(6, surface.queryAccessibleAttribute(AccessibleAttribute.LINE_START, 1));
            assertEquals(12, surface.queryAccessibleAttribute(AccessibleAttribute.LINE_END, 1));

            surface.executeAccessibleAction(AccessibleAction.SET_TEXT_SELECTION, 6, 12);
            assertEquals(6, surface.queryAccessibleAttribute(AccessibleAttribute.SELECTION_START));
            assertEquals(12, surface.queryAccessibleAttribute(AccessibleAttribute.SELECTION_END));
            assertEquals(12, surface.queryAccessibleAttribute(AccessibleAttribute.CARET_OFFSET));
            assertEquals("second", document.view.area().getSelectedText());
            surface.executeAccessibleAction(AccessibleAction.SET_TEXT, "blocked");
            assertFalse(document.session.dirtyProperty().get());

            var edit = (javafx.scene.control.ToggleButton) root.lookup("#edit-in-canvas");
            edit.fire();
            assertEquals(true, surface.queryAccessibleAttribute(AccessibleAttribute.EDITABLE));
            surface.executeAccessibleAction(AccessibleAction.SET_TEXT, "replacement");
            assertEquals("replacement", document.session.textProperty().get());
            document.view.area().undo();
            assertEquals("first\nsecond", document.session.textProperty().get());
            return null;
        });
    }

    @Test
    void optInCanvasEditsUseTheDocumentAndItsUndoHistory() throws Exception {
        open(Files.writeString(directory.resolve("canvas-edit.txt"), "abcd"));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            var edit = (javafx.scene.control.ToggleButton) root.lookup("#edit-in-canvas");
            EditorCanvas surface = canvas();
            var source = document.view.area();
            source.selectRange(1, 3);
            var typed = new KeyEvent(KeyEvent.KEY_TYPED, "X", "", KeyCode.UNDEFINED, false, false, false, false);
            Event.fireEvent(surface, typed);
            assertEquals("abcd", document.session.textProperty().get());

            edit.fire();
            Event.fireEvent(surface, typed);
            assertEquals("aXd", document.session.textProperty().get());
            assertTrue(document.session.dirtyProperty().get());
            source.undo();
            assertEquals("abcd", document.session.textProperty().get());
            source.redo();
            assertEquals("aXd", document.session.textProperty().get());

            source.moveTo(2);
            pressCanvasKey(surface, KeyCode.ENTER);
            assertEquals("aX\nd", source.getText());
            pressCanvasKey(surface, KeyCode.DELETE);
            assertEquals("aX\n", source.getText());
            pressCanvasKey(surface, KeyCode.BACK_SPACE);
            assertEquals("aX", document.session.textProperty().get());

            edit.fire();
            Event.fireEvent(surface, typed);
            assertEquals("aX", document.session.textProperty().get());
            return null;
        });
    }

    @Test
    void canvasNavigationKeepsItsColumnAndCompositionCommitsOnlyOnce() throws Exception {
        open(Files.writeString(directory.resolve("canvas-input.txt"), "abcd\nx\nwxyz"));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            var edit = (javafx.scene.control.ToggleButton) root.lookup("#edit-in-canvas");
            edit.fire();
            EditorCanvas surface = canvas();
            var source = document.view.area();
            source.moveTo(3);
            pressCanvasKey(surface, KeyCode.DOWN);
            assertEquals(6, source.getCaretPosition());
            pressCanvasKey(surface, KeyCode.DOWN);
            assertEquals(10, source.getCaretPosition());
            Event.fireEvent(surface, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.LEFT,
                    true, false, false, false));
            assertEquals("y", source.getSelectedText());

            var preedit = new InputMethodTextRun("漢", InputMethodHighlight.UNSELECTED_RAW);
            Event.fireEvent(surface, new InputMethodEvent(InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                    java.util.List.of(preedit), "", 1));
            assertEquals("abcd\nx\nwxyz", source.getText());
            Event.fireEvent(surface, new InputMethodEvent(InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                    java.util.List.of(), "", 0));
            assertEquals("abcd\nx\nwxyz", source.getText());
            assertEquals("y", source.getSelectedText());
            assertFalse(document.session.dirtyProperty().get());
            assertFalse(source.isUndoAvailable());

            Event.fireEvent(surface, new InputMethodEvent(InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                    java.util.List.of(preedit), "", 1));
            Event.fireEvent(surface, new InputMethodEvent(InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                    java.util.List.of(), "漢", 0));
            assertEquals("abcd\nx\nwx漢z", document.session.textProperty().get());
            source.undo();
            assertEquals("abcd\nx\nwxyz", source.getText());
            var clipboard = javafx.scene.input.Clipboard.getSystemClipboard();
            var previous = new javafx.scene.input.ClipboardContent();
            clipboard.getContentTypes().forEach(type -> previous.put(type, clipboard.getContent(type)));
            try {
                boolean mac = System.getProperty("os.name").startsWith("Mac");
                for (KeyCode shortcut : java.util.List.of(KeyCode.A, KeyCode.C, KeyCode.X, KeyCode.V)) {
                    Event.fireEvent(surface, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", shortcut,
                            false, !mac, false, mac));
                    if (shortcut == KeyCode.C) {
                        assertEquals("abcd\nx\nwxyz", clipboard.getString());
                    } else if (shortcut == KeyCode.X) {
                        assertEquals("", source.getText());
                    }
                }
                assertEquals("abcd\nx\nwxyz", document.session.textProperty().get());
            } finally {
                clipboard.setContent(previous);
            }
            return null;
        });
    }

    private static void pressCanvasKey(EditorCanvas surface, KeyCode key) {
        Event.fireEvent(surface, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key, false, false, false, false));
    }

    @Test
    void clickingPreviewLocatesSourceAndShiftClickExtendsSelectionWithoutEditing() throws Exception {
        String text = "first\nabcd\nlast";
        open(Files.writeString(directory.resolve("click.txt"), text));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            EditorCanvas canvas = canvas();
            click(canvas, origin() + cell() * 2.1, canvas.lineHeight() * 1.5, false);
            assertEquals(8, document.view.area().getCaretPosition());
            assertEquals(8, document.view.area().getAnchor());
            click(canvas, origin() + cell() * 1.1, canvas.lineHeight() * 2.5, true);
            assertEquals(8, document.view.area().getAnchor());
            assertEquals(12, document.view.area().getCaretPosition());
            assertEquals(text.substring(8, 12), document.view.area().getSelectedText());
            assertEquals(text, document.session.textProperty().get());
            assertFalse(document.session.dirtyProperty().get());
            assertFalse(document.view.undoAvailableProperty().get());
            render();
            savePreview("navigation");
            return null;
        });
    }

    @Test
    void draggingAcrossLinesKeepsSourceAnchorAndShiftDragExtendsItWithoutEditing() throws Exception {
        String text = "first\nabcd\nlast";
        open(Files.writeString(directory.resolve("drag.txt"), text));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            EditorCanvas canvas = canvas();
            var area = document.view.area();
            double upperX = origin() + cell() * 2;
            double lowerX = origin() + cell();
            double upperY = canvas.lineHeight() * 1.5;
            double lowerY = canvas.lineHeight() * 2.5;

            mouse(canvas, MouseEvent.MOUSE_PRESSED, lowerX, lowerY, false, true, true);
            mouse(canvas, MouseEvent.MOUSE_DRAGGED, upperX, upperY, false, true, false);
            assertEquals(12, area.getAnchor());
            assertEquals(8, area.getCaretPosition());
            assertEquals("cd\nl", area.getSelectedText());
            mouse(canvas, MouseEvent.MOUSE_RELEASED, upperX, upperY, false, false, false);
            mouse(canvas, MouseEvent.MOUSE_CLICKED, upperX, upperY, false, false, false);
            assertEquals(12, area.getAnchor());

            mouse(canvas, MouseEvent.MOUSE_PRESSED, upperX, upperY, true, true, true);
            mouse(canvas, MouseEvent.MOUSE_DRAGGED, origin(), 1, true, true, false);
            assertEquals(12, area.getAnchor());
            assertEquals(0, area.getCaretPosition());
            assertEquals(text, document.session.textProperty().get());
            assertFalse(document.session.dirtyProperty().get());
            assertFalse(document.view.undoAvailableProperty().get());
            return null;
        });
    }

    @Test
    void draggingOutsidePreviewScrollsBothAxesAndKeepsSourceReadOnly() throws Exception {
        String text = ("long line " + "word ".repeat(100) + "\n").repeat(200);
        open(Files.writeString(directory.resolve("edge-drag.txt"), text));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            EditorCanvas canvas = canvas();
            var area = document.view.area();
            double x = origin() + cell() * 2;
            double y = canvas.lineHeight() / 2;
            mouse(canvas, MouseEvent.MOUSE_PRESSED, x, y, false, true, true);
            mouse(canvas, MouseEvent.MOUSE_DRAGGED, x, canvas.getHeight() + 100, false, true, false);
            int anchor = area.getAnchor();
            int previousLine = area.getCurrentParagraph();
            for (int step = 0; step < 30; step++) {
                canvas.scrollDrag(0.05);
            }
            assertTrue(canvas.scrollY() > 0);
            assertTrue(area.getCurrentParagraph() > previousLine);
            assertEquals(anchor, area.getAnchor());

            mouse(canvas, MouseEvent.MOUSE_DRAGGED, x, -100, false, true, false);
            for (int step = 0; step < 30; step++) {
                canvas.scrollDrag(0.05);
            }
            assertEquals(0, canvas.scrollY());
            assertEquals(0, area.getCurrentParagraph());
            assertEquals(anchor, area.getAnchor());

            mouse(canvas, MouseEvent.MOUSE_DRAGGED, canvas.getWidth() + 100, y, false, true, false);
            int previousColumn = area.getCaretColumn();
            for (int step = 0; step < 20; step++) {
                canvas.scrollDrag(0.05);
            }
            assertTrue(canvas.scrollX() > 0);
            assertTrue(area.getCaretColumn() > previousColumn);
            assertEquals(anchor, area.getAnchor());
            mouse(canvas, MouseEvent.MOUSE_DRAGGED, -100, y, false, true, false);
            for (int step = 0; step < 20; step++) {
                canvas.scrollDrag(0.05);
            }
            assertEquals(0, canvas.scrollX());
            assertEquals(0, area.getCaretColumn());
            mouse(canvas, MouseEvent.MOUSE_RELEASED, -100, y, false, false, false);
            int caret = area.getCaretPosition();
            canvas.scrollDrag(0.05);
            assertEquals(caret, area.getCaretPosition());
            assertEquals(text, document.session.textProperty().get());
            assertFalse(document.session.dirtyProperty().get());
            assertFalse(document.view.undoAvailableProperty().get());
            return null;
        });
    }

    @Test
    void holdingPointerOutsideContinuesScrollingOnAnimationPulses() throws Exception {
        open(Files.writeString(directory.resolve("pulse-drag.txt"), "line\n".repeat(200)));
        EditorCanvas canvas = FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            EditorCanvas surface = canvas();
            mouse(surface, MouseEvent.MOUSE_PRESSED, origin(), surface.lineHeight() / 2, false, true, true);
            mouse(surface, MouseEvent.MOUSE_DRAGGED, origin(), surface.getHeight() + 100, false, true, false);
            return surface;
        });
        try {
            FxTestSupport.await(() -> canvas.scrollY() > canvas.lineHeight());
            FxTestSupport.onFxThread(() -> {
                assertEquals(0, document.view.area().getAnchor());
                assertFalse(document.session.dirtyProperty().get());
                return null;
            });
        } finally {
            FxTestSupport.onFxThread(() -> {
                mouse(canvas, MouseEvent.MOUSE_RELEASED, origin(), canvas.getHeight() + 100, false, false, false);
                return null;
            });
        }
    }

    @Test
    void returningInsideOrClosingPreviewStopsEdgeScrolling() throws Exception {
        open(Files.writeString(directory.resolve("stop-edge-drag.txt"), "line\n".repeat(200)));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            EditorCanvas canvas = canvas();
            double x = origin();
            double y = canvas.lineHeight() / 2;
            mouse(canvas, MouseEvent.MOUSE_PRESSED, x, y, false, true, true);
            mouse(canvas, MouseEvent.MOUSE_DRAGGED, x, canvas.getHeight() + 100, false, true, false);
            canvas.scrollDrag(0.05);
            assertTrue(canvas.scrollY() > 0);
            mouse(canvas, MouseEvent.MOUSE_DRAGGED, x, y, false, true, false);
            double scroll = canvas.scrollY();
            canvas.scrollDrag(0.05);
            assertEquals(scroll, canvas.scrollY());
            mouse(canvas, MouseEvent.MOUSE_DRAGGED, x, canvas.getHeight() + 100, false, true, false);
            menu().fire();
            int caret = document.view.area().getCaretPosition();
            canvas.scrollDrag(0.05);
            assertEquals(0, canvas.scrollY());
            assertEquals(caret, document.view.area().getCaretPosition());
            return null;
        });
    }

    @Test
    void previewKeepsKeyboardFocusAndAllowsCopyWithoutEditingSource() throws Exception {
        String text = "abcd";
        open(Files.writeString(directory.resolve("read-only.txt"), text));
        FxTestSupport.onFxThread(() -> {
            Stage stage = new Stage();
            Scene scene = root.getScene();
            stage.setScene(scene);
            EditorEditMenu edit = new EditorEditMenu(document.view, document.session);
            edit.setScene(scene);
            try {
                stage.show();
                menu().fire();
                render();
                EditorCanvas preview = canvas();
                double y = preview.lineHeight() / 2;
                mouse(preview, MouseEvent.MOUSE_PRESSED, origin(), y, false, true, true);
                assertEquals(preview, scene.getFocusOwner());
                click(preview, origin(), y, false);
                Event.fireEvent(scene.getFocusOwner(), new KeyEvent(KeyEvent.KEY_TYPED,
                        "x", "", KeyCode.UNDEFINED, false, false, false, false));
                assertEquals(text, document.session.textProperty().get());

                mouse(preview, MouseEvent.MOUSE_PRESSED, origin(), y, false, true, true);
                mouse(preview, MouseEvent.MOUSE_DRAGGED, origin() + cell() * 2, y, false, true, false);
                assertEquals(preview, scene.getFocusOwner());
                assertEquals("ab", document.view.area().getSelectedText());
                for (MenuItem item : edit.getItems()) {
                    if (!(item instanceof javafx.scene.control.SeparatorMenuItem)) {
                        assertEquals(!"Copy".equals(item.getText()), item.isDisable(), item.getText());
                    }
                }
                assertFalse(document.session.dirtyProperty().get());

                document.view.area().requestFocus();
                assertTrue(edit.getItems().stream().anyMatch(item -> "Paste".equals(item.getText())
                        && !item.isDisable()));
                Event.fireEvent(scene.getFocusOwner(), new KeyEvent(KeyEvent.KEY_TYPED,
                        "x", "", KeyCode.UNDEFINED, false, false, false, false));
                assertEquals("xcd", document.session.textProperty().get());
            } finally {
                edit.setScene(null);
                stage.hide();
            }
            return null;
        });
    }

    @Test
    void scrolledPreviewAndGutterClicksUseTheCorrectDocumentOffsets() throws Exception {
        FxTestSupport.onFxThread(() -> {
            document.session.replaceText(("a".repeat(100) + "\n").repeat(40));
            menu().fire();
            render();
            EditorCanvas canvas = canvas();
            canvas.scrollToX(cell() * 10);
            canvas.scrollTo(canvas.lineHeight() * 10.25);
            render();
            click(canvas, origin() + cell() * 2.1, canvas.lineHeight() * 0.5, false);
            assertEquals(10 * 101 + 12, document.view.area().getCaretPosition());
            assertEquals(cell() * 10, canvas.scrollX());
            click(canvas, 1, canvas.lineHeight() * 0.5, false);
            assertEquals(10 * 101, document.view.area().getCaretPosition());
            return null;
        });
    }

    @Test
    void previewNavigationSeparatesTypingUndoGroupsEvenWhenCaretDoesNotMove() throws Exception {
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            document.view.area().replaceSelection("x");
            render();
            click(canvas(), origin() + cell() * 1.1, canvas().lineHeight() * 0.5, false);
            document.view.area().replaceSelection("y");
            document.view.area().undo();
            assertEquals("x", document.session.textProperty().get());
            document.view.area().undo();
            assertEquals("", document.session.textProperty().get());
            assertNull(document.session.pathProperty().get());
            return null;
        });
    }

    @Test
    void foregroundSaveBlocksNavigationAndClosedPaneCannotMoveSourceCaret() throws Exception {
        FxTestSupport.onFxThread(() -> {
            document.session.replaceText("abc");
            menu().fire();
            render();
            document.view.area().moveTo(3);
            document.session.save(directory.resolve("saved.txt"), false, false, () -> { },
                    error -> { throw new AssertionError(error); });
            click(canvas(), 1, canvas().lineHeight() * 0.5, false);
            assertEquals(3, document.view.area().getCaretPosition());
            return null;
        });
        awaitIdle();
        FxTestSupport.onFxThread(() -> {
            EditorCanvas retained = canvas();
            click(retained, 1, retained.lineHeight() * 0.5, false);
            assertEquals(0, document.view.area().getCaretPosition());
            menu().fire();
            document.view.area().moveTo(2);
            click(retained, 1, retained.lineHeight() * 0.5, false);
            assertEquals(2, document.view.area().getCaretPosition());
            document.close();
            click(retained, 1, retained.lineHeight() * 0.5, false);
            return null;
        });
    }

    private double origin() {
        Text digits = new Text(Integer.toString(document.session.lineCount()));
        digits.setFont(Font.font("Monospaced", 14));
        return digits.getLayoutBounds().getWidth() + 24;
    }

    private static double cell() {
        Text glyph = new Text("M");
        glyph.setFont(Font.font("Monospaced", 14));
        return glyph.getLayoutBounds().getWidth();
    }

    private static void click(EditorCanvas canvas, double x, double y, boolean shift) {
        mouse(canvas, MouseEvent.MOUSE_CLICKED, x, y, shift, false, true);
    }

    private static void mouse(EditorCanvas canvas, EventType<MouseEvent> type, double x, double y,
            boolean shift, boolean primaryDown, boolean stillSincePress) {
        Event.fireEvent(canvas, new MouseEvent(type, x, y, x, y, MouseButton.PRIMARY, 1,
                shift, false, false, false, primaryDown, false, false, false, false, stillSincePress,
                new PickResult(canvas, new Point3D(x, y, 0), 0)));
    }

    @Test
    void menuOpensLiveReadOnlyPreviewWithoutChangingSelectionHistoryOrDirtyState() throws Exception {
        open(Files.writeString(directory.resolve("source.txt"), "first line\nsecond line\n"));
        FxTestSupport.onFxThread(() -> {
            assertNull(root.lookup("#canvas-preview"));
            document.view.area().selectRange(8, 2);
            menu().fire();
            render();
            assertEquals("Hide Canvas Preview", menu().getText());
            assertEquals(8, document.view.area().getAnchor());
            assertEquals(2, document.view.area().getCaretPosition());
            assertFalse(document.session.dirtyProperty().get());
            assertFalse(document.view.undoAvailableProperty().get());
            EditorCanvas canvas = canvas();
            long original = pixels(canvas);
            document.view.area().appendText("another line\n");
            render();
            assertNotEquals(original, pixels(canvas));
            assertTrue(document.session.dirtyProperty().get());
            document.view.area().undo();
            render();
            assertEquals(original, pixels(canvas));
            assertFalse(document.session.dirtyProperty().get());
            document.view.area().redo();
            render();
            assertNotEquals(original, pixels(canvas));
            assertTrue(document.view.area().isEditable());
            return null;
        });
    }

    @Test
    void previewTracksThemeAndHeaderCanCloseAndReopenIt() throws Exception {
        open(Files.writeString(directory.resolve("Example.java"),
                "class Example {\n\tString text = \"preview\";\n}\n"));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            EditorCanvas first = canvas();
            assertEquals(Color.web("#0d0f12"), background(first));
            savePreview("dark");
            settings.darkThemeProperty().set(false);
            render();
            assertEquals(Color.web("#faf9f5"), background(first));
            Button close = (Button) root.lookup("#close-canvas-preview");
            assertEquals(Color.web("#413c36"), close.getTextFill());
            savePreview("light");
            close.fire();
            render();
            assertNull(root.lookup("#canvas-preview"));
            assertEquals("Show Canvas Preview", menu().getText());
            menu().fire();
            render();
            assertNotEquals(first, canvas());
            assertEquals(Color.web("#faf9f5"), background(canvas()));
            return null;
        });
    }

    @Test
    void editsAndSaveAsKeepScrollWhileSuccessfulOpenAndClearResetIt() throws Exception {
        String text = ("line" + " long".repeat(30) + "\n").repeat(100);
        Path first = Files.writeString(directory.resolve("first.txt"), text);
        Path same = Files.writeString(directory.resolve("same.txt"), text);
        Path destination = directory.resolve("saved.txt");
        open(first);
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            canvas().scrollTo(200);
            canvas().scrollToX(100);
            render();
            document.session.replaceText(0, 1, "L");
            render();
            assertEquals(200, canvas().scrollY());
            assertEquals(100, canvas().scrollX());
            document.view.area().undo();
            document.session.save(destination, false, false, () -> { }, error -> { throw new AssertionError(error); });
            return null;
        });
        awaitIdle();
        FxTestSupport.onFxThread(() -> {
            render();
            assertEquals(200, canvas().scrollY());
            assertEquals(100, canvas().scrollX());
            document.session.open(directory.resolve("missing.txt"), () -> { }, error -> { });
            return null;
        });
        awaitIdle();
        FxTestSupport.onFxThread(() -> {
            render();
            assertEquals(200, canvas().scrollY());
            assertEquals(100, canvas().scrollX());
            return null;
        });
        open(same);
        FxTestSupport.onFxThread(() -> {
            render();
            assertEquals(0, canvas().scrollY(), "Identical text in another document must reset the viewport");
            assertEquals(0, canvas().scrollX());
            canvas().scrollTo(200);
            canvas().scrollToX(100);
            document.session.clearDocument();
            render();
            assertEquals(0, canvas().scrollY());
            assertEquals(0, canvas().scrollX());
            assertEquals(1, document.session.lineCount());
            assertEquals("", document.session.lineText(0));
            return null;
        });
        assertEquals(text, Files.readString(destination));
    }

    @Test
    void closingDetachesListenersAndPendingLayoutsCannotReadClosedSession() throws Exception {
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            EditorCanvas retained = canvas();
            menu().fire();
            document.session.replaceText("later edits");
            document.session.clearDocument();
            settings.darkThemeProperty().set(false);
            document.close();
            retained.resize(300, 200);
            retained.layout();
            assertEquals(Color.web("#0d0f12"), background(retained));
            return null;
        });
    }

    @Test
    void closingDocumentWithVisiblePreviewMakesPendingCanvasLayoutSafe() throws Exception {
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            EditorCanvas retained = canvas();
            document.session.replaceText("pending repaint\n");
            document.close();
            retained.resize(400, 200);
            retained.layout();
            assertEquals(0, retained.scrollY());
            settings.darkThemeProperty().set(false);
            retained.layout();
            assertEquals(Color.web("#0d0f12"), background(retained));
            return null;
        });
    }

    @Test
    void previewPaintsSourceSelectionCaretTabsAndNewlinesInBothThemes() throws Exception {
        String text = "a\tb\n\nlast";
        open(Files.writeString(directory.resolve("selection.txt"), text));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            var area = document.view.area();
            area.selectRange(7, 1);
            render();
            EditorCanvas canvas = canvas();
            double x = origin();
            double h = canvas.lineHeight();
            assertPixel(canvas, x + cell() * 2, 1, "#164e63");
            assertPixel(canvas, x + cell() * 5.5, 1, "#164e63");
            assertPixel(canvas, x + cell() * 0.5, h + 1, "#164e63");
            assertPixel(canvas, x + cell() * 0.5, h * 2 + 1, "#164e63");
            assertPixel(canvas, x + cell(), 4, "#e5e7eb");
            assertPixel(canvas, 0, h + 1, "#0d0f12");
            settings.darkThemeProperty().set(false);
            render();
            assertPixel(canvas, x + cell() * 2, 1, "#d9d2c5");
            area.selectRange(1, 7);
            render();
            assertPixel(canvas, x + cell() * 2, 1, "#d9d2c5");
            area.moveTo(text.length());
            render();
            assertPixel(canvas, x + cell() * 2, 1, "#faf9f5");
            assertPixel(canvas, x + cell() * 4, h * 2 + 4, "#141413");
            assertFalse(document.session.dirtyProperty().get());
            assertFalse(document.view.undoAvailableProperty().get());
            assertEquals(text, document.session.textProperty().get());
            savePreview("selection");
            return null;
        });
    }

    @Test
    void selectionRepaintsAfterEditsUndoAndScrollWithoutLosingHorizontalExtent() throws Exception {
        open(Files.writeString(directory.resolve("selection-scroll.txt"),
                ("x".repeat(100) + "\n").repeat(40)));
        FxTestSupport.onFxThread(() -> {
            menu().fire();
            render();
            EditorCanvas canvas = canvas();
            canvas.scrollTo(10 * canvas.lineHeight());
            canvas.scrollToX(100);
            render();
            double max = canvas.maxScrollX();
            document.view.area().selectRange(1010, 1110);
            render();
            assertEquals(100, canvas.scrollX());
            assertEquals(max, canvas.maxScrollX());
            assertPixel(canvas, origin() + 20, 1, "#164e63");
            assertPixel(canvas, 0, 1, "#0d0f12");
            document.view.area().replaceSelection("short");
            render();
            document.view.area().undo();
            render();
            assertPixel(canvas, origin() + 20, 1, "#164e63");
            assertEquals(1010, document.view.area().getAnchor());
            assertEquals(1110, document.view.area().getCaretPosition());
            menu().fire();
            document.view.area().moveTo(0);
            canvas.layout();
            assertPixel(canvas, origin() + 20, 1, "#0d0f12");
            return null;
        });
    }

    private static void assertPixel(EditorCanvas canvas, double x, double y, String color) {
        WritableImage image = canvas.snapshot(null, null);
        assertEquals(Color.web(color), image.getPixelReader().getColor((int) x, (int) y));
    }

    private void open(Path file) throws Exception {
        FxTestSupport.onFxThread(() -> {
            document.session.open(file, document.view::documentOpened,
                    error -> { throw new AssertionError(error); });
            return null;
        });
        awaitIdle();
    }

    private void awaitIdle() throws Exception {
        FxTestSupport.await(() -> !document.session.busyProperty().get());
    }

    private MenuItem menu() {
        return document.view.area().getContextMenu().getItems().stream()
                .filter(item -> "toggle-canvas-preview".equals(item.getId())).findFirst().orElseThrow();
    }

    private EditorCanvas canvas() {
        return (EditorCanvas) root.lookup("#canvas-preview-surface");
    }

    private void render() {
        root.getStylesheets().setAll(
                getClass().getResource("/styles/shell.css").toExternalForm(),
                getClass().getResource("/styles/editor.css").toExternalForm(),
                getClass().getResource(settings.darkThemeProperty().get()
                        ? "/styles/dark.css" : "/styles/light.css").toExternalForm());
        root.applyCss();
        root.layout();
    }

    private static Color background(EditorCanvas canvas) {
        WritableImage image = canvas.snapshot(null, null);
        return image.getPixelReader().getColor((int) image.getWidth() - 1, (int) image.getHeight() - 1);
    }

    private static long pixels(EditorCanvas canvas) {
        WritableImage image = canvas.snapshot(null, null);
        long hash = 1;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                hash = 31 * hash + image.getPixelReader().getArgb(x, y);
            }
        }
        return hash;
    }

    private void savePreview(String theme) throws Exception {
        WritableImage image = root.snapshot(null, null);
        BufferedImage output = new BufferedImage((int) image.getWidth(), (int) image.getHeight(),
                BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < output.getHeight(); y++) {
            for (int x = 0; x < output.getWidth(); x++) {
                output.setRGB(x, y, image.getPixelReader().getArgb(x, y));
            }
        }
        Path target = Path.of("build", "editor-canvas-preview", "live-" + theme + ".png");
        Files.createDirectories(target.getParent());
        ImageIO.write(output, "png", target.toFile());
    }
}

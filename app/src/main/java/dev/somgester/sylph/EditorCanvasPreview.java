package dev.somgester.sylph;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import javafx.beans.InvalidationListener;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableBooleanValue;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.AccessibleAction;
import javafx.scene.AccessibleAttribute;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.InputMethodRequests;
import javafx.scene.input.InputMethodTextRun;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.paint.Color;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.NavigationActions.SelectionPolicy;
import org.fxmisc.richtext.model.TwoDimensional.Bias;

/** Owns live Canvas subscriptions; closing the pane releases its document and theme listeners. */
final class EditorCanvasPreview extends BorderPane implements AutoCloseable {

    private static final Map<String, Color> DARK_SYNTAX = Map.of(
            "syntax-comment", Color.web("#afbdaf"), "syntax-string", Color.web("#a8d295"),
            "syntax-number", Color.web("#e6bd85"), "syntax-keyword", Color.web("#d0b0ef"),
            "syntax-type", Color.web("#74c7cb"), "syntax-function", Color.web("#e5ce91"),
            "syntax-property", Color.web("#90bde8"), "syntax-invalid", Color.web("#ff9ba1"));

    private static final Map<String, Color> LIGHT_SYNTAX = Map.of(
            "syntax-comment", Color.web("#4e5e48"), "syntax-string", Color.web("#386528"),
            "syntax-number", Color.web("#794b09"), "syntax-keyword", Color.web("#79419d"),
            "syntax-type", Color.web("#145d62"), "syntax-function", Color.web("#6d4e09"),
            "syntax-property", Color.web("#24558b"), "syntax-invalid", Color.web("#9f2631"));

    private final EditorSession session;

    private final ObservableBooleanValue darkTheme;

    private final EditorCanvas canvas;

    private final ChangeListener<String> textListener;

    private final ChangeListener<Number> revisionListener;

    private final ChangeListener<Boolean> themeListener;

    private final CodeArea source;

    private final InvalidationListener selectionListener;

    private final ChangeListener<Boolean> editingBlockedListener;

    private final ToggleButton editMode = new ToggleButton("Edit in Canvas");

    private double verticalTargetX = Double.NaN;

    private boolean closed;

    @SuppressWarnings("this-escape")
    EditorCanvasPreview(EditorSession session, ObservableBooleanValue darkTheme, CodeArea source,
            Runnable onClose,
            BiConsumer<EditorCanvas.Position, Boolean> onNavigate, Runnable focusChanged) {
        this.session = session;
        this.source = source;
        this.darkTheme = darkTheme;
        canvas = new AccessibleCanvas(session);
        canvas.setSyntax(this::syntaxForLine);
        // Resolve positions at render time, after text and selection updates have settled.
        canvas.setSelectionSource(() -> {
            var anchor = source.offsetToPosition(source.getAnchor(), Bias.Forward);
            var caret = source.offsetToPosition(source.getCaretPosition(), Bias.Forward);
            return new EditorCanvas.Selection(new EditorCanvas.Position(anchor.getMajor(), anchor.getMinor()),
                    new EditorCanvas.Position(caret.getMajor(), caret.getMinor()));
        });
        selectionListener = observable -> {
            canvas.requestLayout();
            canvas.notifyAccessibleAttributeChanged(AccessibleAttribute.CARET_OFFSET);
            canvas.notifyAccessibleAttributeChanged(AccessibleAttribute.SELECTION_START);
            canvas.notifyAccessibleAttributeChanged(AccessibleAttribute.SELECTION_END);
        };
        source.anchorProperty().addListener(selectionListener);
        source.caretPositionProperty().addListener(selectionListener);
        canvas.setId("canvas-preview-surface");
        setId("canvas-preview");
        setMinWidth(180);
        Label title = new Label("Canvas Preview · Read-only");
        title.setTooltip(new Tooltip("Click to locate source, drag to select, or hold Shift to extend selection."));
        canvas.setOnNavigate((position, extend) -> {
            verticalTargetX = Double.NaN;
            if (!closed) {
                onNavigate.accept(position, extend);
            }
        });
        Button close = new Button("Close");
        close.setId("close-canvas-preview");
        close.setAccessibleText("Close Canvas Preview");
        close.getStyleClass().add("chrome-action");
        close.setOnAction(event -> onClose.run());
        editMode.setId("edit-in-canvas");
        editMode.getStyleClass().add("chrome-action");
        editMode.disableProperty().bind(session.editingBlockedProperty());
        canvas.focusedProperty().addListener((observable, previous, focused) -> {
            focusChanged.run();
            if (!focused) {
                canvas.setComposition("");
                verticalTargetX = Double.NaN;
            }
        });
        var inputRequests = new InputMethodRequests() {
            @Override
            public Point2D getTextLocation(int offset) {
                Point2D point = canvas.inputLocation(caretPosition(), offset);
                return point == null ? Point2D.ZERO : point;
            }

            @Override
            public int getLocationOffset(int x, int y) {
                return -1;
            }

            @Override
            public void cancelLatestCommittedText() { }

            @Override
            public String getSelectedText() {
                return source.getSelectedText();
            }
        };
        editMode.setOnAction(event -> {
            boolean editing = editMode.isSelected();
            title.setText(editing ? "Canvas Editor" : "Canvas Preview · Read-only");
            canvas.setComposition("");
            canvas.notifyAccessibleAttributeChanged(AccessibleAttribute.EDITABLE);
            canvas.setInputMethodRequests(editing ? inputRequests : null);
            canvas.setOnInputMethodTextChanged(editing ? this::composeInCanvas : null);
            canvas.requestFocus();
        });
        canvas.addEventHandler(KeyEvent.KEY_TYPED, this::typeInCanvas);
        canvas.addEventHandler(KeyEvent.KEY_PRESSED, this::editInCanvas);
        BorderPane header = new BorderPane(title, null, new HBox(6, editMode, close), null, null);
        header.setId("canvas-preview-header");
        setTop(header);
        setCenter(canvas);
        textListener = (observable, previous, text) -> {
            canvas.setComposition("");
            canvas.refresh();
            canvas.notifyAccessibleAttributeChanged(AccessibleAttribute.TEXT);
        };
        revisionListener = (observable, previous, revision) -> {
            canvas.setComposition("");
            canvas.setDocument(session);
            verticalTargetX = Double.NaN;
        };
        themeListener = (observable, previous, dark) -> updateTheme();
        editingBlockedListener = (observable, previous, blocked) -> {
            canvas.cancelDrag();
            canvas.setComposition("");
            canvas.notifyAccessibleAttributeChanged(AccessibleAttribute.EDITABLE);
        };
        session.textProperty().addListener(textListener);
        session.documentRevisionProperty().addListener(revisionListener);
        session.editingBlockedProperty().addListener(editingBlockedListener);
        darkTheme.addListener(themeListener);
        updateTheme();
    }

    void setDiagnosticSeverity(java.util.function.IntUnaryOperator severity) {
        canvas.setDiagnosticSeverity(severity);
    }

    Bounds caretBounds() {
        return canvas.caretBounds(caretPosition());
    }

    EditorCanvas focusedSurface() {
        return !closed && canvas.isFocused() ? canvas : null;
    }

    boolean editingEnabled() {
        return !closed && editMode.isSelected();
    }

    private boolean canEdit() {
        return editingEnabled() && source.isEditable();
    }

    private void typeInCanvas(KeyEvent event) {
        String text = event.getCharacter();
        if (canEdit() && !event.isMetaDown() && (!event.isControlDown() || event.isAltDown())
                && !text.isEmpty() && text.codePoints().noneMatch(Character::isISOControl)) {
            source.replaceSelection(text);
            finishEdit(event);
        }
    }

    private void editInCanvas(KeyEvent event) {
        if (!canEdit()) {
            return;
        }
        if (event.isShortcutDown() && !event.isAltDown()) {
            if (editShortcut(event)) {
                finishEdit(event);
            }
            return;
        }
        if (event.isAltDown() || event.isControlDown() || event.isMetaDown()) {
            return;
        }
        if (navigate(event)) {
            followCaret();
            event.consume();
            return;
        }
        switch (event.getCode()) {
            case ENTER -> source.replaceSelection("\n");
            case BACK_SPACE -> {
                if (source.getSelection().getLength() == 0) {
                    source.deletePreviousChar();
                } else {
                    source.replaceSelection("");
                }
            }
            case DELETE -> {
                if (source.getSelection().getLength() == 0) {
                    source.deleteNextChar();
                } else {
                    source.replaceSelection("");
                }
            }
            default -> {
                return;
            }
        }
        finishEdit(event);
    }

    private boolean editShortcut(KeyEvent event) {
        if (event.isShiftDown() && event.getCode() != KeyCode.Z) {
            return false;
        }
        switch (event.getCode()) {
            case A -> source.selectAll();
            case C -> source.copy();
            case X -> source.cut();
            case V -> source.paste();
            case Z -> {
                if (event.isShiftDown()) {
                    source.redo();
                } else {
                    source.undo();
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean navigate(KeyEvent event) {
        KeyCode key = event.getCode();
        if (key != KeyCode.LEFT && key != KeyCode.RIGHT && key != KeyCode.HOME && key != KeyCode.END
                && key != KeyCode.UP && key != KeyCode.DOWN) {
            return false;
        }
        source.getUndoManager().preventMerge();
        SelectionPolicy selection = event.isShiftDown() ? SelectionPolicy.ADJUST : SelectionPolicy.CLEAR;
        if (key == KeyCode.UP || key == KeyCode.DOWN) {
            var caret = caretPosition();
            if (Double.isNaN(verticalTargetX)) {
                verticalTargetX = canvas.caretX(caret);
            }
            int line = Math.clamp(caret.line() + (key == KeyCode.UP ? -1 : 1), 0, session.lineCount() - 1);
            if (line != caret.line()) {
                source.moveTo(line, canvas.columnAt(line, verticalTargetX), selection);
            }
            return true;
        }
        verticalTargetX = Double.NaN;
        if (!event.isShiftDown() && source.getSelection().getLength() != 0
                && (key == KeyCode.LEFT || key == KeyCode.RIGHT)) {
            source.moveTo(key == KeyCode.LEFT ? source.getSelection().getStart() : source.getSelection().getEnd());
        } else {
            switch (key) {
                case LEFT -> source.previousChar(selection);
                case RIGHT -> source.nextChar(selection);
                case HOME -> source.paragraphStart(selection);
                case END -> source.paragraphEnd(selection);
                default -> throw new IllegalStateException("Unexpected navigation key");
            }
        }
        return true;
    }

    private void composeInCanvas(InputMethodEvent event) {
        if (!canEdit()) {
            return;
        }
        if (!event.getCommitted().isEmpty()) {
            source.getUndoManager().preventMerge();
            source.replaceSelection(event.getCommitted());
            source.getUndoManager().preventMerge();
            verticalTargetX = Double.NaN;
        }
        canvas.setComposition(event.getComposed().stream().map(InputMethodTextRun::getText)
                .collect(java.util.stream.Collectors.joining()));
        followCaret();
        event.consume();
    }

    private EditorCanvas.Position caretPosition() {
        var caret = source.offsetToPosition(source.getCaretPosition(), Bias.Forward);
        return new EditorCanvas.Position(caret.getMajor(), caret.getMinor());
    }

    void followCaret() {
        source.requestFollowCaret();
        canvas.reveal(caretPosition());
    }

    private void finishEdit(KeyEvent event) {
        verticalTargetX = Double.NaN;
        canvas.setComposition("");
        followCaret();
        event.consume();
    }

    void refreshSyntax() {
        canvas.requestLayout();
    }

    private List<EditorCanvas.ColoredRange> syntaxForLine(int line) {
        if (line >= source.getParagraphs().size()) {
            return List.of();
        }
        var paragraph = source.getParagraph(line);
        if (!paragraph.getText().equals(session.lineText(line))) {
            return List.of();
        }
        var palette = darkTheme.get() ? DARK_SYNTAX : LIGHT_SYNTAX;
        var ranges = new ArrayList<EditorCanvas.ColoredRange>();
        int start = 0;
        for (var span : paragraph.getStyleSpans()) {
            int end = start + span.getLength();
            if (end > start) {
                for (String style : span.getStyle()) {
                    Color color = palette.get(style);
                    if (color != null) {
                        ranges.add(new EditorCanvas.ColoredRange(start, end, color));
                        break;
                    }
                }
            }
            start = end;
        }
        return ranges;
    }

    private void updateTheme() {
        if (darkTheme.get()) {
            canvas.setSelectionColor(Color.web("#164e63"));
            canvas.setDiagnosticColors(Color.web("#ff9ba1"), Color.web("#e6bd85"));
            canvas.setColors(Color.web("#0d0f12"), Color.web("#e5e7eb"), Color.web("#7f8a9d"));
        } else {
            canvas.setSelectionColor(Color.web("#d9d2c5"));
            canvas.setDiagnosticColors(Color.web("#9f2631"), Color.web("#794b09"));
            canvas.setColors(Color.web("#faf9f5"), Color.web("#141413"), Color.web("#75695b"));
        }
    }

    private final class AccessibleCanvas extends EditorCanvas {
        AccessibleCanvas(TextLines document) {
            super(document);
            setAccessibleRole(AccessibleRole.TEXT_AREA);
            setAccessibleRoleDescription("Canvas document");
        }

        @Override
        public Object queryAccessibleAttribute(AccessibleAttribute attribute, Object... parameters) {
            if (closed) {
                return super.queryAccessibleAttribute(attribute, parameters);
            }
            return switch (attribute) {
                case TEXT -> source.getText();
                case EDITABLE -> canEdit();
                case CARET_OFFSET -> source.getCaretPosition();
                case SELECTION_START -> source.getSelection().getStart();
                case SELECTION_END -> source.getSelection().getEnd();
                case LINE_FOR_OFFSET -> positionAt((int) parameters[0]).line();
                case LINE_START -> session.offsetAt(lineIndex(parameters), 0);
                case LINE_END -> {
                    int line = lineIndex(parameters);
                    yield session.offsetAt(line, session.lineText(line).length());
                }
                case OFFSET_AT_POINT -> {
                    Point2D point = screenToLocal((Point2D) parameters[0]);
                    yield point == null ? -1 : hitTest(point.getX(), point.getY())
                            .map(position -> session.offsetAt(position.line(), position.column())).orElse(-1);
                }
                case BOUNDS_FOR_RANGE -> textBounds(parameters);
                default -> super.queryAccessibleAttribute(attribute, parameters);
            };
        }

        @Override
        public void executeAccessibleAction(AccessibleAction action, Object... parameters) {
            if (closed) {
                return;
            }
            switch (action) {
                case SET_TEXT_SELECTION -> {
                    if (!session.editingBlockedProperty().get()) {
                        source.getUndoManager().preventMerge();
                        source.selectRange(clampOffset((int) parameters[0]), clampOffset((int) parameters[1]));
                        verticalTargetX = Double.NaN;
                        followCaret();
                    }
                }
                case SHOW_TEXT_RANGE -> reveal(positionAt((int) parameters[0]));
                case SET_TEXT -> {
                    if (canEdit() && parameters[0] instanceof String text && !text.equals(source.getText())) {
                        source.getUndoManager().preventMerge();
                        source.replaceText(text);
                        source.getUndoManager().preventMerge();
                        followCaret();
                    }
                }
                default -> super.executeAccessibleAction(action, parameters);
            }
        }

        private int lineIndex(Object[] parameters) {
            return Math.clamp((int) parameters[0], 0, session.lineCount() - 1);
        }

        private int clampOffset(int offset) {
            return Math.clamp(offset, 0, source.getLength());
        }

        private Position positionAt(int offset) {
            var position = source.offsetToPosition(clampOffset(offset), Bias.Forward);
            return new Position(position.getMajor(), position.getMinor());
        }

        private Bounds[] textBounds(Object[] parameters) {
            int start = clampOffset((int) parameters[0]);
            int end = clampOffset((int) parameters[1]);
            // JavaFX accessibility queries give the final character's index, inclusive.
            return end < start || start == source.getLength() ? new Bounds[0]
                    : visibleTextBounds(positionAt(start), positionAt(Math.min(end + 1, source.getLength())));
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            editMode.disableProperty().unbind();
            canvas.setInputMethodRequests(null);
            canvas.setOnInputMethodTextChanged(null);
            session.textProperty().removeListener(textListener);
            session.documentRevisionProperty().removeListener(revisionListener);
            session.editingBlockedProperty().removeListener(editingBlockedListener);
            darkTheme.removeListener(themeListener);
            source.anchorProperty().removeListener(selectionListener);
            source.caretPositionProperty().removeListener(selectionListener);
            canvas.setSelectionSource(() -> null);
            canvas.setSyntax(line -> List.of());
            canvas.setDiagnosticSeverity(line -> 0);
            canvas.setOnNavigate((position, extend) -> { });
            canvas.setDocument(new PieceTable());
        }
    }
}

package dev.somgester.sylph;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.value.ObservableValue;
import javafx.event.EventHandler;
import javafx.scene.Node;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import org.fxmisc.richtext.CodeArea;
import org.reactfx.Subscription;

final class EditorCompletion implements AutoCloseable {

    private final EditorView host;

    private final CodeArea area;

    private final ObservableValue<EditorLanguage> language;

    private final InvalidationListener languageListener = observable -> dismiss();

    private final ListView<CompletionEdit> list = new ListView<>();

    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1, action -> {
        Thread thread = new Thread(action, "sylph-completion");
        thread.setDaemon(true);
        return thread;
    });

    private final Subscription textChanges;

    private final InvalidationListener caretListener = observable -> hide();

    private final InvalidationListener focusListener = observable -> {
        dismiss();
    };

    private final InvalidationListener resizeListener = observable -> dismiss();

    private final EventHandler<KeyEvent> keys = this::keyPressed;

    private final EventHandler<MouseEvent> mouse = event -> {
        for (Node node = event.getPickResult().getIntersectedNode(); node != null; node = node.getParent()) {
            if (node == list) {
                return;
            }
        }
        dismiss();
    };

    private final EventHandler<ScrollEvent> scroll = event -> dismiss();

    private Future<?> pending;

    private long revision;

    private long textRevision;

    private boolean closed;

    private boolean applying;

    private String snapshot;

    private int snapshotCaret;

    private List<CompletionEdit> localCandidates = List.of();

    private List<CompletionEdit> serverCandidates = List.of();

    private CompletableFuture<?> serverPending;

    private EditorLanguageFeatures features;

    @SuppressWarnings("this-escape")
    EditorCompletion(EditorView host, CodeArea area, ObservableValue<EditorLanguage> language) {
        this.host = host;
        this.area = area;
        this.language = language;
        language.addListener(languageListener);
        worker.setRemoveOnCancelPolicy(true);
        list.setId("completion-list");
        list.setAccessibleText("Code and document word suggestions");
        list.setManaged(false);
        list.setVisible(false);
        list.setFocusTraversable(false);
        list.setFixedCellSize(28);
        list.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                for (Node node = event.getPickResult().getIntersectedNode(); node != null; node = node.getParent()) {
                    if (node instanceof ListCell<?> cell && !cell.isEmpty()) {
                        list.getSelectionModel().select(cell.getIndex());
                        accept();
                        event.consume();
                        break;
                    }
                }
            }
        });
        host.getChildren().add(list);
        host.addEventFilter(KeyEvent.KEY_PRESSED, keys);
        host.addEventFilter(MouseEvent.MOUSE_PRESSED, mouse);
        host.addEventFilter(ScrollEvent.SCROLL, scroll);
        area.caretPositionProperty().addListener(caretListener);
        area.selectionProperty().addListener(caretListener);
        host.languageSurfaceProperty().addListener(focusListener);
        area.editableProperty().addListener(focusListener);
        area.sceneProperty().addListener(focusListener);
        host.widthProperty().addListener(resizeListener);
        host.heightProperty().addListener(resizeListener);
        textChanges = area.plainTextChanges().subscribe(change -> {
            dismiss();
            if (applying) {
                return;
            }
            long requestedText = textRevision;
            int expectedCaret = change.getPosition() + change.getInserted().length();
            // RichTextFX updates the caret as part of the edit; capture it after that update.
            Platform.runLater(() -> {
                if (!closed && textRevision == requestedText && area.getCaretPosition() == expectedCaret) {
                    request(false);
                }
            });
        });
    }

    private boolean eligible() {
        Node surface = host.focusedLanguageSurface();
        if (closed || !host.completionFocus() || !area.isEditable() || area.getScene() == null
                || area.getSelection().getLength() != 0) {
            return false;
        }
        for (Node node = surface; node != null; node = node.getParent()) {
            if (!node.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private void keyPressed(KeyEvent event) {
        if (!host.completionFocus()) {
            return;
        }
        if (event.getCode() == KeyCode.SPACE && event.isControlDown()
                && !event.isShiftDown() && !event.isAltDown() && !event.isMetaDown()) {
            dismiss();
            request(true);
            event.consume();
            return;
        }
        if (event.getCode() == KeyCode.ESCAPE) {
            boolean visible = list.isVisible();
            dismiss();
            if (visible) {
                event.consume();
            }
            return;
        }
        if (!list.isVisible() || event.isControlDown() || event.isMetaDown() || event.isAltDown()
                || event.isShiftDown()) {
            return;
        }
        switch (event.getCode()) {
            case DOWN, UP -> {
                int delta = event.getCode() == KeyCode.DOWN ? 1 : -1;
                int index = Math.clamp(list.getSelectionModel().getSelectedIndex() + delta,
                        0, list.getItems().size() - 1);
                list.getSelectionModel().select(index);
                list.scrollTo(index);
            }
            case ENTER, TAB -> accept();
            default -> { return; }
        }
        event.consume();
    }

    private void request(boolean manual) {
        hide();
        if (!eligible()) {
            return;
        }
        long requestedRevision = revision;
        String text = area.getText();
        int caret = area.getCaretPosition();
        EditorLanguage requestedLanguage = language.getValue();
        pending = worker.schedule(() -> {
            try {
                var found = LanguageCompletions.suggest(text, caret, manual ? 0 : 2, requestedLanguage);
                Platform.runLater(() -> {
                    if (revision == requestedRevision && eligible() && area.getCaretPosition() == caret
                            && area.getText().equals(text)) {
                        snapshot = text;
                        snapshotCaret = caret;
                        localCandidates = found.suggestions().stream()
                                .map(word -> CompletionEdit.local(found, word)).toList();
                        publish();
                        if (features != null && revision == requestedRevision) {
                            var requested = features.complete(text, caret, manual, found);
                            serverPending = requested;
                            requested.whenComplete((candidates, error) -> Platform.runLater(() -> {
                                if (error == null && revision == requestedRevision && eligible()
                                        && area.getCaretPosition() == caret && area.getText().equals(text)) {
                                    serverCandidates = candidates;
                                    publish();
                                }
                            }));
                        }
                    }
                });
            } catch (CancellationException cancelled) {
                // A newer edit, navigation, or close superseded this snapshot.
            }
        }, manual ? 0 : 120, TimeUnit.MILLISECONDS);
    }

    void setLanguageFeatures(EditorLanguageFeatures value) {
        dismiss();
        features = value;
    }

    private void publish() {
        var selected = list.getSelectionModel().getSelectedItem();
        boolean preserve = list.getSelectionModel().getSelectedIndex() > 0;
        var merged = new LinkedHashMap<String, CompletionEdit>();
        serverCandidates.forEach(word -> merged.putIfAbsent(word.label(), word));
        localCandidates.forEach(word -> merged.putIfAbsent(word.label(), word));
        if (merged.isEmpty()) {
            return;
        }
        list.getItems().setAll(merged.values().stream().limit(50).toList());
        var previous = preserve && selected != null ? merged.get(selected.label()) : null;
        if (previous != null && list.getItems().contains(previous)) {
            list.getSelectionModel().select(previous);
        } else {
            list.getSelectionModel().selectFirst();
        }
        show();
    }

    private void show() {
        host.applyCss();
        host.layout();
        var bounds = host.completionCaretBounds();
        if (bounds == null) {
            hide();
            return;
        }
        var below = host.screenToLocal(bounds.getMinX(), bounds.getMaxY());
        double width = Math.min(320, host.getWidth() - 8);
        double height = Math.min(Math.min(8, list.getItems().size()) * 28 + 2, host.getHeight() - 8);
        if (width < 80 || height < 30) {
            hide();
            return;
        }
        double y = below.getY();
        if (y + height > host.getHeight() - 4) {
            y = host.screenToLocal(0, bounds.getMinY()).getY() - height;
        }
        list.resizeRelocate(Math.clamp(below.getX(), 4, host.getWidth() - width - 4),
                Math.clamp(y, 4, host.getHeight() - height - 4), width, height);
        list.setVisible(true);
        list.toFront();
    }

    private void accept() {
        var word = list.getSelectionModel().getSelectedItem();
        boolean current = word != null && snapshot != null && eligible()
                && area.getCaretPosition() == snapshotCaret && area.getText().equals(snapshot);
        dismiss();
        if (current) {
            area.getUndoManager().preventMerge();
            applying = true;
            try {
                word.apply(area);
            } finally {
                applying = false;
            }
            area.getUndoManager().preventMerge();
            area.requestFollowCaret();
            host.followCanvasLanguageResult();
        }
    }

    private void hide() {
        revision++;
        if (pending != null) {
            pending.cancel(true);
            pending = null;
        }
        list.setVisible(false);
        list.getItems().clear();
        if (serverPending != null) {
            serverPending.cancel(true);
            serverPending = null;
        }
        localCandidates = List.of();
        serverCandidates = List.of();
        snapshot = null;
    }

    void dismiss() {
        textRevision++;
        hide();
    }

    @Override
    public void close() {
        if (!closed) {
            dismiss();
            closed = true;
            worker.shutdownNow();
            textChanges.unsubscribe();
            language.removeListener(languageListener);
            host.removeEventFilter(KeyEvent.KEY_PRESSED, keys);
            host.removeEventFilter(MouseEvent.MOUSE_PRESSED, mouse);
            host.removeEventFilter(ScrollEvent.SCROLL, scroll);
            area.caretPositionProperty().removeListener(caretListener);
            area.selectionProperty().removeListener(caretListener);
            host.languageSurfaceProperty().removeListener(focusListener);
            area.editableProperty().removeListener(focusListener);
            area.sceneProperty().removeListener(focusListener);
            host.widthProperty().removeListener(resizeListener);
            host.heightProperty().removeListener(resizeListener);
            host.getChildren().remove(list);
        }
    }
}

package dev.somgester.sylph;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import javafx.animation.AnimationTimer;
import javafx.geometry.BoundingBox;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.geometry.VPos;
import javafx.scene.Cursor;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;

/** Renders a virtualized document surface. Its owner handles editing input. */
class EditorCanvas extends Region {

    record Position(int line, int column) { }

    record Selection(Position anchor, Position caret) {
        Position start() {
            return compare(anchor, caret) <= 0 ? anchor : caret;
        }

        Position end() {
            return compare(anchor, caret) <= 0 ? caret : anchor;
        }

        private static int compare(Position first, Position second) {
            int lines = Integer.compare(first.line(), second.line());
            return lines == 0 ? Integer.compare(first.column(), second.column()) : lines;
        }
    }

    private Supplier<Selection> selection = () -> null;

    private Color selectionColor = Color.web("#164e63");

    record ColoredRange(int start, int end, Color color) { }

    private IntFunction<List<ColoredRange>> syntax = line -> List.of();

    void setSyntax(IntFunction<List<ColoredRange>> source) {
        syntax = source;
        requestLayout();
    }

    private java.util.function.IntUnaryOperator diagnosticSeverity = line -> 0;

    void setDiagnosticSeverity(java.util.function.IntUnaryOperator severity) {
        diagnosticSeverity = severity;
        requestLayout();
    }

    private record RenderedLine(int number, String text) { }

    private final Canvas canvas = new Canvas();

    private final Font font = Font.font("Monospaced", 14);

    private final CanvasTextMetrics metrics = new CanvasTextMetrics(font);

    private final double lineHeight;

    private final double baseline;

    private BiConsumer<Position, Boolean> onNavigate = (position, extend) -> { };

    private Position dragOrigin;

    private boolean dragExtendsSelection;

    private boolean dragging;

    private double dragX;

    private double dragY;

    private long previousDragFrame;

    private final AnimationTimer dragScroll = new AnimationTimer() {
        @Override
        public void handle(long now) {
            if (previousDragFrame != 0) {
                double seconds = Math.min(0.05, (now - previousDragFrame) / 1_000_000_000.0);
                previousDragFrame = now;
                scrollDrag(seconds);
            } else {
                previousDragFrame = now;
            }
        }
    };

    private TextLines document;

    private double scrollY;

    private double scrollX;

    private double maxScrollX;

    // Grow lazily as rows are visited; content edits invalidate the learned extent.
    private double knownWidth;

    private String composition = "";

    private Color background = Color.web("#0f172a");

    private Color foreground = Color.web("#e2e8f0");

    private Color diagnosticError = Color.web("#ff9ba1");

    private Color diagnosticWarning = Color.web("#e6bd85");

    void setDiagnosticColors(Color error, Color warning) {
        diagnosticError = error;
        diagnosticWarning = warning;
        requestLayout();
    }

    private Color gutter = Color.web("#94a3b8");

    @SuppressWarnings("this-escape")
    EditorCanvas(TextLines document) {
        this.document = Objects.requireNonNull(document, "document");
        lineHeight = metrics.lineHeight();
        baseline = metrics.baseline();
        getChildren().add(canvas);
        setMinSize(0, 0);
        setPrefSize(640, 400);
        setFocusTraversable(true);
        setCursor(Cursor.TEXT);
        addEventHandler(MouseEvent.MOUSE_PRESSED, this::prepareDrag);
        addEventHandler(MouseEvent.MOUSE_DRAGGED, this::extendDrag);
        addEventHandler(MouseEvent.MOUSE_RELEASED, event -> cancelDrag());
        focusedProperty().addListener((observable, previous, focused) -> {
            if (!focused) {
                cancelDrag();
            }
        });
        sceneProperty().addListener((observable, previous, scene) -> cancelDrag());
        visibleProperty().addListener((observable, previous, visible) -> {
            if (!visible) {
                cancelDrag();
            }
        });
        addEventHandler(MouseEvent.MOUSE_CLICKED, event -> {
            if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 1
                    && event.isStillSincePress() && !hasNavigationModifier(event)) {
                hitTest(event.getX(), event.getY()).ifPresent(position -> {
                    onNavigate.accept(position, event.isShiftDown());
                    event.consume();
                });
            }
        });
        addEventHandler(ScrollEvent.SCROLL, event -> {
            if (!event.isControlDown() && !event.isMetaDown()) {
                double previousX = scrollX;
                double previousY = scrollY;
                double horizontal = event.getDeltaX();
                if (event.isShiftDown() && horizontal == 0) {
                    horizontal = event.getDeltaY();
                }
                if (horizontal != 0) {
                    scrollToX(scrollX - horizontal);
                }
                if (!event.isShiftDown() && event.getDeltaY() != 0) {
                    scrollTo(scrollY - event.getDeltaY());
                }
                if (previousX != scrollX || previousY != scrollY) {
                    event.consume();
                }
            }
        });
    }

    private void prepareDrag(MouseEvent event) {
        requestFocus();
        cancelDrag();
        if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 1
                && !hasNavigationModifier(event)) {
            dragOrigin = hitTest(event.getX(), event.getY()).orElse(null);
            dragExtendsSelection = event.isShiftDown();
        }
    }

    private void extendDrag(MouseEvent event) {
        if (!event.isPrimaryButtonDown() || hasNavigationModifier(event)) {
            cancelDrag();
            return;
        }
        if (dragOrigin == null || event.isStillSincePress()) {
            return;
        }
        dragX = event.getX();
        dragY = event.getY();
        updateDragSelection();
        if (dragging) {
            if (edgeVelocity(dragX, getWidth()) != 0 || edgeVelocity(dragY, getHeight()) != 0) {
                dragScroll.start();
            } else {
                stopDragScroll();
            }
            event.consume();
        }
    }

    private void updateDragSelection() {
        double y = Math.clamp(dragY, 0, Math.max(0, Math.nextDown(getHeight())));
        double x = dragX < 0 && scrollX > 0 ? metrics.measure(Integer.toString(document.lineCount())) + 24
                : Math.clamp(dragX, 0, Math.max(0, Math.nextDown(getWidth())));
        hitTest(x, y).ifPresent(position -> {
            if (!dragging) {
                dragging = true;
                onNavigate.accept(dragOrigin, dragExtendsSelection);
            }
            onNavigate.accept(position, true);
        });
    }

    // One elapsed-time step; kept separate from the pulse clock for deterministic input tests.
    void scrollDrag(double seconds) {
        if (!dragging || !Double.isFinite(seconds) || seconds <= 0) {
            return;
        }
        if (getWidth() <= 0 || getHeight() <= 0) {
            cancelDrag();
            return;
        }
        double previousX = scrollX;
        double previousY = scrollY;
        double elapsed = Math.min(seconds, 0.05);
        scrollToX(scrollX + edgeVelocity(dragX, getWidth()) * elapsed);
        scrollTo(scrollY + edgeVelocity(dragY, getHeight()) * elapsed);
        updateDragSelection();
        if (scrollX == previousX && scrollY == previousY) {
            stopDragScroll();
        }
    }

    private double edgeVelocity(double coordinate, double extent) {
        double outside = coordinate < 0 ? coordinate : coordinate > extent ? coordinate - extent : 0;
        return outside == 0 || extent <= 0 ? 0
                : Math.copySign(lineHeight * Math.clamp(Math.abs(outside) / lineHeight * 8, 4, 40), outside);
    }

    private void stopDragScroll() {
        dragScroll.stop();
        previousDragFrame = 0;
    }

    private static boolean hasNavigationModifier(MouseEvent event) {
        return event.isControlDown() || event.isMetaDown() || event.isAltDown();
    }

    void cancelDrag() {
        stopDragScroll();
        dragOrigin = null;
        dragging = false;
    }

    void setDocument(TextLines value) {
        document = Objects.requireNonNull(value, "document");
        scrollY = 0;
        scrollX = 0;
        maxScrollX = 0;
        metrics.clear();
        refresh();
    }

    void setOnNavigate(BiConsumer<Position, Boolean> action) {
        onNavigate = Objects.requireNonNull(action, "action");
    }

    void setSelectionSource(Supplier<Selection> source) {
        selection = Objects.requireNonNull(source, "source");
        requestLayout();
    }

    void setSelectionColor(Color color) {
        selectionColor = Objects.requireNonNull(color, "color");
        requestLayout();
    }

    Optional<Position> hitTest(double x, double y) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) {
            throw new IllegalArgumentException("Hit-test coordinates must be finite");
        }
        layout();
        int count = document.lineCount();
        if (getWidth() == 0 || getHeight() == 0 || count == 0) {
            return Optional.empty();
        }
        int line = Math.clamp((int) Math.floor((y + scrollY) / lineHeight), 0, count - 1);
        double gutterWidth = metrics.measure(Integer.toString(count)) + 16;
        int column = x < gutterWidth ? 0
                : metrics.columnAt(document.lineText(line), x - gutterWidth - 8 + scrollX);
        return Optional.of(new Position(line, column));
    }

    void setColors(Color background, Color foreground, Color gutter) {
        Objects.requireNonNull(background, "background");
        Objects.requireNonNull(foreground, "foreground");
        Objects.requireNonNull(gutter, "gutter");
        this.background = background;
        this.foreground = foreground;
        this.gutter = gutter;
        requestLayout();
    }

    double lineHeight() {
        return lineHeight;
    }

    double scrollY() {
        return scrollY;
    }

    double scrollX() {
        return scrollX;
    }

    double maxScrollX() {
        return maxScrollX;
    }

    void scrollToX(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Horizontal scroll offset must be finite");
        }
        scrollX = Math.clamp(value, 0, maxScrollX);
        requestLayout();
    }

    void scrollTo(double value) {
        scrollY = LineViewport.layout(document.lineCount(), lineHeight, getHeight(), value, 1).scrollY();
        requestLayout();
    }

    double caretX(Position position) {
        return metrics.caretX(document.lineText(position.line()), position.column());
    }

    int columnAt(int line, double x) {
        return metrics.columnAt(document.lineText(line), x);
    }

    void setComposition(String text) {
        composition = text;
        requestLayout();
    }

    Point2D inputLocation(Position position, int offset) {
        double gutterWidth = metrics.measure(Integer.toString(document.lineCount())) + 16;
        double left = gutterWidth + 8 + caretX(position) - scrollX;
        double prefixWidth = metrics.measure(composition.substring(0, Math.clamp(offset, 0, composition.length())));
        return localToScreen(left + prefixWidth, (position.line() + 1) * lineHeight - scrollY);
    }

    Bounds caretBounds(Position position) {
        Point2D bottom = inputLocation(position, 0);
        if (bottom == null) {
            return null;
        }
        Point2D local = screenToLocal(bottom);
        if (local == null || local.getY() < lineHeight || local.getY() > getHeight()
                || local.getX() < 0 || local.getX() > getWidth()) {
            return null;
        }
        return localToScreen(new BoundingBox(local.getX(), local.getY() - lineHeight, 1, lineHeight));
    }

    Bounds[] visibleTextBounds(Position start, Position end) {
        layout();
        var viewport = LineViewport.layout(document.lineCount(), lineHeight, getHeight(), scrollY, 0);
        double gutterWidth = metrics.measure(Integer.toString(document.lineCount())) + 16;
        double origin = gutterWidth + 8 - scrollX;
        List<Bounds> result = new ArrayList<>();
        for (int line = Math.max(start.line(), viewport.firstLine());
                line < Math.min(end.line() + 1, viewport.endLine()); line++) {
            String text = document.lineText(line);
            int from = line == start.line() ? start.column() : 0;
            int to = line == end.line() ? end.column() : text.length();
            for (var span : metrics.selectionSpans(text, from, to)) {
                double left = Math.max(gutterWidth, origin + span.start());
                double right = Math.min(getWidth(), origin + span.end());
                double top = Math.max(0, viewport.lineY(line));
                double bottom = Math.min(getHeight(), viewport.lineY(line) + lineHeight);
                if (right > left && bottom > top) {
                    Bounds bounds = localToScreen(new BoundingBox(left, top, right - left, bottom - top));
                    if (bounds != null) {
                        result.add(bounds);
                    }
                }
            }
        }
        return result.toArray(Bounds[]::new);
    }

    void reveal(Position position) {
        double top = position.line() * lineHeight;
        if (top < scrollY) {
            scrollTo(top);
        } else if (top + lineHeight > scrollY + getHeight()) {
            scrollTo(top + lineHeight - getHeight());
        }

        String line = document.lineText(position.line());
        double gutterWidth = metrics.measure(Integer.toString(document.lineCount())) + 16;
        double visibleWidth = Math.max(0, getWidth() - gutterWidth - 16);
        double x = metrics.caretX(line, position.column());
        knownWidth = Math.max(knownWidth, metrics.width(line));
        maxScrollX = Math.max(0, knownWidth - visibleWidth);
        if (x < scrollX) {
            scrollToX(x);
        } else if (x > scrollX + visibleWidth) {
            scrollToX(x - visibleWidth);
        }
    }

    // Owners call this after edits; the surface never subscribes to mutable document state.
    void refresh() {
        cancelDrag();
        knownWidth = 0;
        requestLayout();
    }

    @Override
    protected void layoutChildren() {
        canvas.setWidth(getWidth());
        canvas.setHeight(getHeight());
        LineViewport viewport = LineViewport.layout(document.lineCount(), lineHeight, getHeight(), scrollY, 1);
        scrollY = viewport.scrollY();
        GraphicsContext graphics = canvas.getGraphicsContext2D();
        graphics.clearRect(0, 0, getWidth(), getHeight());
        graphics.setFill(background);
        graphics.fillRect(0, 0, getWidth(), getHeight());
        if (getWidth() == 0 || viewport.firstLine() == viewport.endLine()) {
            return;
        }
        graphics.setFont(font);
        graphics.setTextBaseline(VPos.BASELINE);
        double gutterWidth = metrics.measure(Integer.toString(Math.max(1, document.lineCount()))) + 16;
        List<RenderedLine> rows = new ArrayList<>();
        for (int line = viewport.firstLine(); line < viewport.endLine(); line++) {
            RenderedLine row = new RenderedLine(line, document.lineText(line));
            rows.add(row);
            knownWidth = Math.max(knownWidth, metrics.width(row.text()));
            double y = viewport.lineY(line) + baseline;
            graphics.setTextAlign(TextAlignment.RIGHT);
            graphics.setFill(gutter);
            graphics.fillText(Integer.toString(line + 1), gutterWidth - 8, y);
            int severity = diagnosticSeverity.applyAsInt(line);
            if (severity > 0) {
                graphics.setFill(severity == 1 ? diagnosticError : diagnosticWarning);
                graphics.fillOval(3, viewport.lineY(line) + (lineHeight - 4) / 2, 4, 4);
            }
        }
        double availableWidth = Math.max(0, getWidth() - gutterWidth - 16);
        maxScrollX = Math.max(0, knownWidth - availableWidth);
        scrollX = Math.clamp(scrollX, 0, maxScrollX);
        graphics.save();
        try {
            graphics.beginPath();
            graphics.rect(gutterWidth, 0, Math.max(0, getWidth() - gutterWidth), getHeight());
            graphics.clip();
            Selection current = selection.get();
            graphics.setTextAlign(TextAlignment.LEFT);
            for (RenderedLine row : rows) {
                double top = viewport.lineY(row.number());
                double origin = gutterWidth + 8 - scrollX;
                drawSelection(graphics, row, current, origin, top);
                graphics.setFill(foreground);
                drawLine(graphics, row.text(), origin, top + baseline);
                drawSyntax(graphics, row, origin, top);
                graphics.setFill(foreground);
                if (current != null && current.caret().line() == row.number()) {
                    int column = Math.clamp(current.caret().column(), 0, row.text().length());
                    double x = origin + metrics.caretX(row.text(), column);
                    if (!composition.isEmpty()) {
                        double width = metrics.measure(composition);
                        graphics.setFill(background);
                        graphics.fillRect(x, top, width, lineHeight);
                        graphics.setFill(foreground);
                        graphics.fillText(composition, x, top + baseline);
                        graphics.fillRect(x, top + lineHeight - 2, width, 1);
                    } else {
                        graphics.fillRect(Math.floor(x), top + 2, 1, lineHeight - 4);
                    }
                }
            }
        } finally {
            graphics.restore();
        }
    }

    private void drawSelection(GraphicsContext graphics, RenderedLine row, Selection current,
            double origin, double top) {
        if (current == null || current.anchor().equals(current.caret())) {
            return;
        }
        Position start = current.start();
        Position end = current.end();
        if (row.number() < start.line() || row.number() > end.line()) {
            return;
        }
        int from = row.number() == start.line() ? Math.clamp(start.column(), 0, row.text().length()) : 0;
        int to = row.number() == end.line() ? Math.clamp(end.column(), from, row.text().length())
                : row.text().length();
        graphics.setFill(selectionColor);
        for (CanvasTextMetrics.Span span : metrics.selectionSpans(row.text(), from, to)) {
            graphics.fillRect(origin + span.start(), top, span.end() - span.start(), lineHeight);
        }
        // A small end marker makes selected newlines and empty lines visible.
        if (row.number() < end.line()) {
            graphics.fillRect(origin + metrics.width(row.text()), top, metrics.measure(" "), lineHeight);
        }
    }

    private void drawSyntax(GraphicsContext graphics, RenderedLine row, double origin, double top) {
        // Clip the same shaped line to each token color so tabs and bidi positions stay aligned.
        var colors = new java.util.LinkedHashMap<Color, List<CanvasTextMetrics.Span>>();
        for (ColoredRange range : syntax.apply(row.number())) {
            colors.computeIfAbsent(range.color(), ignored -> new ArrayList<>())
                    .addAll(metrics.selectionSpans(row.text(), range.start(), range.end()));
        }
        colors.forEach((color, spans) -> {
            graphics.save();
            try {
                graphics.beginPath();
                for (var span : spans) {
                    graphics.rect(origin + span.start(), top, span.end() - span.start(), lineHeight);
                }
                graphics.clip();
                graphics.setFill(color);
                drawLine(graphics, row.text(), origin, top + baseline);
            } finally {
                graphics.restore();
            }
        });
    }

    private void drawLine(GraphicsContext graphics, String text, double origin, double y) {
        int start = 0;
        double x = 0;
        for (int tab = text.indexOf('\t'); tab >= 0; tab = text.indexOf('\t', start)) {
            String segment = text.substring(start, tab);
            graphics.fillText(segment, origin + x, y);
            x = metrics.nextTab(x, segment);
            start = tab + 1;
        }
        graphics.fillText(text.substring(start), origin + x, y);
    }
}

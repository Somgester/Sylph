package dev.somgester.sylph;

import java.util.Optional;
import javafx.css.PseudoClass;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

final class WorkModePage extends BorderPane implements AutoCloseable {

    private static final PseudoClass EXPLAINING = PseudoClass.getPseudoClass("explaining");

    private final VBox lines = new VBox(4);

    private final Label hint = new Label("Play the example, then select a line to see how it works.");

    private VBox openLine;

    private final ToggleButton pause = new ToggleButton("Pause");

    private final Timeline timer = new Timeline(new KeyFrame(Duration.millis(350), event -> revealNext()));

    private WorkModeReveal reveal;

    WorkModePage(Runnable onBack) {
        setId("work-mode-page");
        setPadding(new Insets(16));
        Label title = new Label("Work Mode Preview");
        title.getStyleClass().add("work-mode-title");
        title.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(title, Priority.ALWAYS);
        Button back = new Button("Back to editor");
        back.setId("work-mode-back");
        back.setOnAction(event -> onBack.run());
        HBox heading = new HBox(12, title, back);
        heading.setAlignment(Pos.CENTER_LEFT);
        hint.getStyleClass().add("work-mode-hint");
        hint.setWrapText(true);
        setTop(new VBox(5, heading, hint));
        lines.setId("work-mode-code");
        ScrollPane code = new ScrollPane(lines);
        code.getStyleClass().add("work-mode-surface");
        code.setFitToWidth(true);
        BorderPane.setMargin(code, new Insets(16, 0, 12, 0));
        setCenter(code);

        Button play = new Button("Play example");
        play.setId("work-mode-play");
        play.getStyleClass().add("work-mode-play");
        play.setOnAction(event -> playExample());
        pause.setId("work-mode-pause");
        pause.setDisable(true);
        pause.setOnAction(event -> setPaused(pause.isSelected()));
        HBox controls = new HBox(8, play, pause);
        controls.setAlignment(Pos.CENTER_LEFT);
        setBottom(controls);
        timer.setCycleCount(Timeline.INDEFINITE);
    }

    private void playExample() {
        timer.stop();
        dismissExplanation();
        lines.getChildren().clear();
        reveal = new WorkModeReveal();
        reveal.receive("int price = 12;", Optional.of("Store the price of one item."));
        reveal.receive("int quantity = 3;", Optional.of("Store the number of items."));
        reveal.receive("int total = price * quantity;", Optional.of("Multiply to find the total price."));
        pause.setSelected(false);
        pause.setDisable(false);
        setPaused(false);
    }

    private void setPaused(boolean paused) {
        pause.setText(paused ? "Resume" : "Pause");
        if (paused) {
            reveal.pause();
            timer.pause();
        } else {
            reveal.resume();
            timer.play();
        }
    }

    private void revealNext() {
        var next = reveal.revealNext();
        if (next.isEmpty()) {
            timer.stop();
            pause.setDisable(true);
            return;
        }
        var line = next.orElseThrow();
        Label number = new Label(Integer.toString(line.number()));
        number.getStyleClass().add("work-mode-line-number");
        Label code = new Label(line.code());
        code.getStyleClass().add("work-mode-line-code");
        HBox content = new HBox(12, number, code);
        content.setAlignment(Pos.CENTER_LEFT);
        if (line.explanation().isEmpty()) {
            content.getStyleClass().add("work-mode-line");
            lines.getChildren().add(content);
            return;
        }
        Label thought = new Label("•••");
        thought.getStyleClass().add("work-mode-thought");
        content.getChildren().add(thought);

        Button row = new Button();
        row.setId("work-mode-line-" + line.number());
        row.getStyleClass().add("work-mode-line");
        row.setMaxWidth(Double.MAX_VALUE);
        row.setGraphic(content);
        row.setAccessibleText("Explain line " + line.number() + ", " + line.code());
        row.setOnAction(event -> toggleExplanation((VBox) row.getParent(), line));
        lines.getChildren().add(new VBox(row));
    }

    private void toggleExplanation(VBox lineRow, WorkModeReveal.Line line) {
        boolean alreadyOpen = openLine == lineRow;
        dismissExplanation();
        if (alreadyOpen) {
            return;
        }
        openLine = lineRow;
        openLine.getChildren().getFirst().pseudoClassStateChanged(EXPLAINING, true);
        Label caption = new Label("Why this line?");
        caption.getStyleClass().add("work-mode-bubble-heading");
        Label explanation = new Label(line.explanation().orElseThrow());
        explanation.setId("work-mode-explanation");
        explanation.setWrapText(true);
        Region cloud = new Region();
        cloud.getStyleClass().add("work-mode-cloud");
        cloud.setMouseTransparent(true);
        VBox message = new VBox(4, caption, explanation);
        message.getStyleClass().add("work-mode-bubble-message");
        StackPane bubble = new StackPane(cloud, message);
        bubble.getStyleClass().add("work-mode-bubble");
        Region smallDot = new Region();
        smallDot.getStyleClass().add("work-mode-bubble-dot-small");
        Region dot = new Region();
        dot.getStyleClass().add("work-mode-bubble-dot");
        VBox annotation = new VBox(3, smallDot, dot, bubble);
        annotation.setId("work-mode-annotation");
        openLine.getChildren().add(annotation);
    }

    boolean dismissExplanation() {
        if (openLine == null) {
            return false;
        }
        openLine.getChildren().getFirst().pseudoClassStateChanged(EXPLAINING, false);
        openLine.getChildren().removeLast();
        openLine = null;
        return true;
    }

    @Override
    public void close() {
        timer.stop();
    }
}

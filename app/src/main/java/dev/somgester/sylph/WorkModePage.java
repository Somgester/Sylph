package dev.somgester.sylph;

import java.util.Optional;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.util.Duration;

final class WorkModePage extends BorderPane implements AutoCloseable {

    private final TextArea code = output("work-mode-code", "Code", "Play the example to preview Work Mode.");

    private final TextArea explanations = output("work-mode-explanations", "Line explanations", "");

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
        setTop(new HBox(12, title, back));
        BorderPane.setMargin(code, new Insets(12, 0, 12, 0));
        setCenter(code);

        Button play = new Button("Play example");
        play.setId("work-mode-play");
        play.setOnAction(event -> playExample());
        pause.setId("work-mode-pause");
        pause.setDisable(true);
        pause.setOnAction(event -> setPaused(pause.isSelected()));
        ToggleButton explain = new ToggleButton("Show explanations");
        explain.setId("work-mode-explain");
        explanations.setWrapText(true);
        explanations.setPrefWidth(250);
        BorderPane.setMargin(explanations, new Insets(12, 0, 12, 12));
        explain.setOnAction(event -> {
            setRight(explain.isSelected() ? explanations : null);
            explain.setText(explain.isSelected() ? "Hide explanations" : "Show explanations");
        });
        HBox controls = new HBox(8, play, pause, explain);
        controls.setAlignment(Pos.CENTER_LEFT);
        setBottom(controls);
        timer.setCycleCount(Timeline.INDEFINITE);
    }

    private static TextArea output(String id, String label, String placeholder) {
        TextArea area = new TextArea();
        area.setId(id);
        area.setAccessibleText(label);
        area.setPromptText(placeholder);
        area.setEditable(false);
        return area;
    }

    private void playExample() {
        timer.stop();
        code.clear();
        explanations.clear();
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
        code.appendText(line.code() + "\n");
        line.explanation().ifPresent(text -> explanations.appendText("Line " + line.number() + "  " + text + "\n"));
    }

    @Override
    public void close() {
        timer.stop();
    }
}

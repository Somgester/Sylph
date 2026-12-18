package dev.somgester.sylph;

import java.io.IOException;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

final class StartupModePage extends StackPane implements AutoCloseable {

    private static final String GREETING = "Welcome to Sylph. Would you like manual editing or Work Mode?";

    private final Button stopGreeting = new Button("Stop greeting");

    private Task<Void> greeting;

    private boolean greetingStarted;

    StartupModePage(Runnable openEditor, Runnable openWorkMode) {
        setId("startup-mode-page");
        setPadding(new Insets(20));
        Label title = new Label("How do you want to start?");
        title.getStyleClass().add("startup-mode-title");
        Label detail = new Label("Open the editor or start with a prompt in Work Mode.");
        detail.getStyleClass().add("startup-mode-detail");
        detail.setWrapText(true);

        Button manual = new Button("Manual editing");
        manual.setId("startup-manual");
        manual.setDefaultButton(true);
        manual.setOnAction(event -> openEditor.run());
        Button work = new Button("Work Mode");
        work.setId("startup-work-mode");
        work.setOnAction(event -> openWorkMode.run());
        stopGreeting.setId("startup-stop-greeting");
        stopGreeting.setVisible(false);
        stopGreeting.managedProperty().bind(stopGreeting.visibleProperty());
        stopGreeting.setOnAction(event -> close());
        HBox choices = new HBox(10, manual, work, stopGreeting);

        VBox card = new VBox(14, title, detail, choices);
        card.getStyleClass().add("startup-mode-card");
        card.setPadding(new Insets(24));
        card.setMaxWidth(440);
        card.setMaxHeight(Region.USE_PREF_SIZE);
        card.setAlignment(Pos.CENTER_LEFT);
        getChildren().add(card);
    }

    void playGreeting(WorkModeSpeechPlayback.Voice voice) {
        if (voice == null || greetingStarted) {
            return;
        }
        greetingStarted = true;
        stopGreeting.setVisible(true);
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws IOException, InterruptedException {
                voice.speak(GREETING);
                return null;
            }
        };
        greeting = task;
        task.setOnSucceeded(event -> finishGreeting());
        task.setOnFailed(event -> finishGreeting());
        Thread.ofVirtual().name("sylph-startup-greeting").start(task);
    }

    private void finishGreeting() {
        greeting = null;
        stopGreeting.setVisible(false);
    }

    @Override
    public void close() {
        if (greeting != null) {
            greeting.setOnSucceeded(null);
            greeting.setOnFailed(null);
            greeting.cancel();
            finishGreeting();
        }
    }
}

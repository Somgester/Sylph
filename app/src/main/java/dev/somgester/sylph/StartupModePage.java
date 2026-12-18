package dev.somgester.sylph;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Pattern;
import javafx.animation.PauseTransition;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

final class StartupModePage extends StackPane implements AutoCloseable {

    private static final String GREETING = "Welcome to Sylph. Would you like manual editing or Work Mode?";

    private static final Pattern WORK = Pattern.compile("\\bwork mode\\b");

    private static final Pattern MANUAL = Pattern.compile("\\b(?:manual mode|manual editing|manually)\\b");

    private static final Pattern NEGATION = Pattern.compile("\\b(?:no|not|never|don t|dont)\\b");

    private final Button stopGreeting = new Button("Stop greeting");

    private final WorkModeVoiceInput voice;

    private final PauseTransition afterGreeting = new PauseTransition(Duration.millis(220));

    private Task<Void> greeting;

    private boolean greetingStarted;

    StartupModePage(Runnable openEditor, Runnable openWorkMode, WorkModeVoiceInput.Speech speech) {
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
        stopGreeting.setOnAction(event -> cancelGreeting());
        HBox choices = new HBox(10, manual, work);

        VBox card = new VBox(14, title, detail, choices);
        HBox audio = new HBox(10, stopGreeting);
        if (speech == null) {
            voice = null;
            audio.visibleProperty().bind(stopGreeting.visibleProperty());
        } else {
            detail.setText("Choose a mode, or use Talk and say “manual mode” or “Work Mode”.");
            voice = new WorkModeVoiceInput(speech, () -> {
                cancelGreeting();
                detail.setText("Listening. Say “manual mode” or “Work Mode”.");
            }, detail::setText,
                    transcript -> chooseFromSpeech(transcript, manual, work, detail));
            voice.setId("startup-voice");
            audio.getChildren().addFirst(voice);
            afterGreeting.setOnFinished(event -> voice.fire());
        }
        audio.managedProperty().bind(audio.visibleProperty());
        card.getChildren().add(audio);
        card.getStyleClass().add("startup-mode-card");
        card.setPadding(new Insets(24));
        card.setMaxWidth(440);
        card.setMaxHeight(Region.USE_PREF_SIZE);
        card.setAlignment(Pos.CENTER_LEFT);
        getChildren().add(card);
    }

    private static void chooseFromSpeech(String transcript, Button manual, Button work, Label detail) {
        String words = transcript.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").strip();
        boolean workMode = WORK.matcher(words).find();
        boolean manualMode = MANUAL.matcher(words).find();
        if (workMode == manualMode || NEGATION.matcher(words).find()) {
            detail.setText("Say “manual mode” or “Work Mode”, or choose a button.");
        } else if (workMode) {
            work.fire();
        } else {
            manual.fire();
        }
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
        task.setOnSucceeded(event -> {
            finishGreeting();
            if (this.voice != null) {
                afterGreeting.playFromStart();
            }
        });
        task.setOnFailed(event -> finishGreeting());
        Thread.ofVirtual().name("sylph-startup-greeting").start(task);
    }

    private void finishGreeting() {
        greeting = null;
        stopGreeting.setVisible(false);
    }

    @Override
    public void close() {
        cancelGreeting();
        if (voice != null) {
            voice.close();
        }
    }

    private void cancelGreeting() {
        afterGreeting.stop();
        if (greeting != null) {
            greeting.setOnSucceeded(null);
            greeting.setOnFailed(null);
            greeting.cancel();
            finishGreeting();
        }
    }
}

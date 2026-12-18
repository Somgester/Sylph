package dev.somgester.sylph;

import java.io.IOException;
import javafx.concurrent.Task;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

final class WorkModeSpeechPlayback extends VBox implements AutoCloseable {

    @FunctionalInterface
    interface Voice {
        void speak(String text) throws IOException, InterruptedException;
    }

    private Task<Void> pending;

    private final Button play = new Button("Read aloud");

    WorkModeSpeechPlayback(String explanation, Voice voice, Runnable beforePlayback) {
        super(4);
        play.setId("work-mode-read-aloud");
        Label status = new Label();
        status.setId("work-mode-speech-status");
        status.setWrapText(true);
        status.managedProperty().bind(status.textProperty().isNotEmpty());
        play.setOnAction(event -> {
            if (pending != null) {
                close();
                return;
            }
            beforePlayback.run();
            play.setText("Stop reading");
            status.setText("");
            Task<Void> task = new Task<>() {
                @Override
                protected Void call() throws IOException, InterruptedException {
                    voice.speak(explanation);
                    return null;
                }
            };
            pending = task;
            task.setOnSucceeded(done -> {
                pending = null;
                play.setText("Read aloud");
            });
            task.setOnFailed(failure -> {
                pending = null;
                play.setText("Read aloud");
                status.setText(task.getException().getMessage());
            });
            Thread.ofVirtual().name("sylph-speech-playback").start(task);
        });
        getChildren().addAll(play, status);
    }

    @Override
    public void close() {
        if (pending != null) {
            pending.setOnSucceeded(null);
            pending.setOnFailed(null);
            pending.cancel();
            pending = null;
            play.setText("Read aloud");
        }
    }
}

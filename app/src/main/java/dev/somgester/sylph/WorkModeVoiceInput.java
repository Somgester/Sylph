package dev.somgester.sylph;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;

final class WorkModeVoiceInput extends Button implements AutoCloseable {

    @FunctionalInterface
    interface Speech {
        String capture(BooleanSupplier stop, Runnable processing) throws IOException, InterruptedException;
    }

    private Task<String> pending;

    WorkModeVoiceInput(TextField prompt, Consumer<String> status, Speech speech) {
        super("Talk");
        setId("work-mode-voice");
        setAccessibleText("Record voice input");
        setOnAction(event -> record(prompt, status, speech));
    }

    private void record(TextField prompt, Consumer<String> status, Speech speech) {
        var stopped = new AtomicBoolean();
        Task<String> task = new Task<>() {
            @Override
            protected String call() throws IOException, InterruptedException {
                return speech.capture(stopped::get, () -> Platform.runLater(() -> {
                    if (pending == this) {
                        setDisable(true);
                        setText("Transcribing…");
                        setAccessibleText("Transcribing voice input");
                    }
                }));
            }
        };
        pending = task;
        setText("Stop");
        setAccessibleText("Stop recording");
        setOnAction(event -> {
            stopped.set(true);
            setDisable(true);
        });
        task.setOnSucceeded(event -> {
            String transcript = task.getValue();
            if (transcript.isBlank()) {
                status.accept("No speech was transcribed.");
            } else {
                String existing = prompt.getText();
                prompt.setText(existing.isBlank() ? transcript : existing.stripTrailing() + " " + transcript);
                prompt.positionCaret(prompt.getLength());
                status.accept("Transcript added. Review your prompt before running it.");
            }
            ready(prompt, status, speech);
        });
        task.setOnFailed(event -> {
            status.accept("Voice input failed. " + task.getException().getMessage());
            ready(prompt, status, speech);
        });
        Thread.ofVirtual().name("sylph-voice-input").start(task);
    }

    private void ready(TextField prompt, Consumer<String> status, Speech speech) {
        pending = null;
        setText("Talk");
        setAccessibleText("Record voice input");
        setDisable(false);
        setOnAction(event -> record(prompt, status, speech));
    }

    @Override
    public void close() {
        if (pending != null) {
            pending.setOnSucceeded(null);
            pending.setOnFailed(null);
            pending.cancel();
            pending = null;
        }
    }
}

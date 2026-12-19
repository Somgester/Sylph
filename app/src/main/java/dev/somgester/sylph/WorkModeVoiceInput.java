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
        this(prompt, status, speech, "Transcript added. Review your prompt before running it.");
        setId("work-mode-voice");
    }

    WorkModeVoiceInput(TextField prompt, Consumer<String> status, Speech speech, String transcriptStatus) {
        this(speech, () -> { }, status, transcript -> {
            String existing = prompt.getText();
            prompt.setText(existing.isBlank() ? transcript : existing.stripTrailing() + " " + transcript);
            prompt.positionCaret(prompt.getLength());
            status.accept(transcriptStatus);
        });
    }

    WorkModeVoiceInput(Speech speech, Runnable beforeRecording, Consumer<String> status,
            Consumer<String> onTranscript) {
        super("Talk");
        setAccessibleText("Record voice input");
        setOnAction(event -> record(speech, beforeRecording, status, onTranscript));
    }

    private void record(Speech speech, Runnable beforeRecording, Consumer<String> status,
            Consumer<String> onTranscript) {
        beforeRecording.run();
        var stopped = new AtomicBoolean();
        Task<String> task = new Task<>() {
            @Override
            protected String call() throws IOException, InterruptedException {
                return speech.capture(stopped::get, () -> Platform.runLater(() -> {
                    if (pending == this) {
                        setDisable(true);
                        setText("Transcribing…");
                        setAccessibleText("Transcribing voice input");
                        status.accept("Transcribing…");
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
            ready(speech, beforeRecording, status, onTranscript);
            if (transcript.isBlank()) {
                status.accept("No speech was transcribed.");
            } else {
                onTranscript.accept(transcript);
            }
        });
        task.setOnFailed(event -> {
            status.accept("Voice input failed. " + task.getException().getMessage());
            ready(speech, beforeRecording, status, onTranscript);
        });
        Thread.ofVirtual().name("sylph-voice-input").start(task);
    }

    private void ready(Speech speech, Runnable beforeRecording, Consumer<String> status,
            Consumer<String> onTranscript) {
        pending = null;
        setText("Talk");
        setAccessibleText("Record voice input");
        setDisable(false);
        setOnAction(event -> record(speech, beforeRecording, status, onTranscript));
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

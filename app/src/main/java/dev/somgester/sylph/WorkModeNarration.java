package dev.somgester.sylph;

import java.io.IOException;
import java.text.BreakIterator;
import java.util.Locale;
import java.util.function.Consumer;
import javafx.concurrent.Task;
import javafx.scene.control.ToggleButton;

final class WorkModeNarration extends ToggleButton {

    private final WorkModeSpeechPlayback.Voice voice;

    private final Consumer<String> status;

    private Task<Void> pending;

    WorkModeNarration(WorkModeSpeechPlayback.Voice voice, Consumer<String> status) {
        super("Speak explanations");
        this.voice = voice;
        this.status = status;
        setId("work-mode-narration");
        selectedProperty().addListener((observable, previous, enabled) -> {
            if (!enabled) {
                stop();
            }
        });
    }

    boolean isSpeaking() {
        return pending != null;
    }

    void speak(String explanation) {
        if (!isSelected() || explanation.isBlank()) {
            return;
        }
        Task<Void> task = new Task<>() {
            @Override
            protected Void call() throws IOException, InterruptedException {
                var sentences = BreakIterator.getSentenceInstance(Locale.ENGLISH);
                sentences.setText(explanation);
                int start = sentences.first();
                for (int end = sentences.next(); end != BreakIterator.DONE && !isCancelled();
                        start = end, end = sentences.next()) {
                    String sentence = explanation.substring(start, end).strip();
                    if (!sentence.isEmpty()) {
                        voice.speak(sentence);
                    }
                }
                return null;
            }
        };
        pending = task;
        task.setOnSucceeded(event -> pending = null);
        task.setOnFailed(event -> {
            pending = null;
            setSelected(false);
            status.accept("Could not speak the explanation. " + task.getException().getMessage());
        });
        Thread.ofVirtual().name("sylph-work-narration").start(task);
    }

    void stop() {
        if (pending != null) {
            pending.setOnSucceeded(null);
            pending.setOnFailed(null);
            pending.cancel();
            pending = null;
        }
    }
}

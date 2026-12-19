package dev.somgester.sylph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class WorkModeVoiceInputTest {

    @TempDir
    Path directory;

    @BeforeAll
    static void initialize() throws InterruptedException {
        FxTestSupport.initialize();
    }

    @Test
    void stoppingVoiceInputAddsTextWithoutRunningThePrompt() throws Exception {
        var scene = FxTestSupport.onFxThread(() -> new Scene(
                new WorkModePage(() -> { }, null, new WorkModeCredentials(), (stop, processing) -> {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    while (!stop.getAsBoolean() && System.nanoTime() < deadline) {
                        Thread.sleep(10);
                    }
                    assertTrue(stop.getAsBoolean());
                    processing.run();
                    return "and 3";
                }), 650, 450));
        try {
            FxTestSupport.onFxThread(() -> {
                ((TextField) scene.lookup("#work-mode-prompt")).setText("Add 12");
                Button voice = (Button) scene.lookup("#work-mode-voice");
                voice.fire();
                assertEquals("Stop", voice.getText());
                voice.fire();
                return null;
            });
            FxTestSupport.await(() -> ((TextField) scene.lookup("#work-mode-prompt"))
                    .getText().equals("Add 12 and 3"));
            FxTestSupport.onFxThread(() -> {
                assertEquals("Talk", ((Button) scene.lookup("#work-mode-voice")).getText());
                assertTrue(scene.lookup("#work-mode-pause").isDisabled());
                return null;
            });
        } finally {
            FxTestSupport.onFxThread(() -> {
                ((WorkModePage) scene.getRoot()).close();
                return null;
            });
        }
    }

    @Test
    void planModeAddsARecordedGoalAndWaitsForDraftConfirmation() throws Exception {
        var recording = new CountDownLatch(1);
        var page = FxTestSupport.onFxThread(() -> {
            var plan = new PlanModePage(() -> { }, null, new PlanModeWebSearch(), uri -> { }, (stop, processing) -> {
                recording.countDown();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (!stop.getAsBoolean() && System.nanoTime() < deadline) {
                    Thread.sleep(10);
                }
                assertTrue(stop.getAsBoolean());
                processing.run();
                return "keyboard shortcuts";
            });
            new Scene(plan, 650, 450);
            ((TextField) plan.lookup("#plan-mode-goal")).setText("Add");
            ((Button) plan.lookup("#plan-mode-voice")).fire();
            return plan;
        });
        try {
            assertTrue(recording.await(3, TimeUnit.SECONDS));
            FxTestSupport.onFxThread(() -> {
                Button voice = (Button) page.lookup("#plan-mode-voice");
                assertEquals("Stop", voice.getText());
                voice.fire();
                return null;
            });
            FxTestSupport.await(() -> ((TextField) page.lookup("#plan-mode-goal"))
                    .getText().equals("Add keyboard shortcuts"));
            FxTestSupport.onFxThread(() -> {
                var output = (TextArea) page.lookup("#plan-mode-output");
                assertTrue(output.getText().isEmpty());
                ((Button) page.lookup("#plan-mode-draft")).fire();
                assertTrue(output.getText().startsWith("# Add keyboard shortcuts\n"));
                return null;
            });
        } finally {
            FxTestSupport.onFxThread(() -> {
                page.close();
                return null;
            });
        }
    }

    @Test
    void closingPlanModeCancelsAnActiveRecording() throws Exception {
        var started = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        var page = FxTestSupport.onFxThread(() -> {
            var plan = new PlanModePage(() -> { }, null, new PlanModeWebSearch(), uri -> { }, (stop, processing) -> {
                started.countDown();
                try {
                    Thread.sleep(5000);
                } finally {
                    finished.countDown();
                }
                return "late transcript";
            });
            new Scene(plan, 650, 450);
            ((Button) plan.lookup("#plan-mode-voice")).fire();
            return plan;
        });
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS));
        } finally {
            FxTestSupport.onFxThread(() -> {
                page.close();
                return null;
            });
        }
        assertTrue(finished.await(3, TimeUnit.SECONDS));
        FxTestSupport.onFxThread(() -> {
            assertTrue(((TextField) page.lookup("#plan-mode-goal")).getText().isEmpty());
            return null;
        });
    }

    @Test
    void startupRecordingRequiresSpeechBeforeEndingOnSilence() {
        var detector = new StartupSpeechEnd();
        byte[] quiet = new byte[640];
        byte[] voice = new byte[640];
        for (int index = 1; index < voice.length; index += 2) {
            voice[index] = 4;
        }
        for (int index = 0; index < 70; index++) {
            detector.accept(quiet, quiet.length);
        }
        assertFalse(detector.heardSpeech());
        assertFalse(detector.finished());
        detector.accept(voice, voice.length);
        detector.accept(quiet, quiet.length);
        assertFalse(detector.heardSpeech());
        for (int index = 0; index < 4; index++) {
            detector.accept(voice, voice.length);
        }
        assertTrue(detector.heardSpeech());
        for (int index = 0; index < 59; index++) {
            detector.accept(quiet, quiet.length);
        }
        assertFalse(detector.finished());
        detector.accept(quiet, quiet.length);
        assertTrue(detector.finished());
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void passesWaveAudioToTheLocalExecutableAndCleansUp() throws Exception {
        Path model = Files.createFile(directory.resolve("model with spaces.bin"));
        Path seen = directory.resolve("seen");
        Path executable = Files.writeString(directory.resolve("whisper fixture"), """
                #!/usr/bin/env bash
                set -euo pipefail
                [[ "$1" == --model && -f "$2" && "$3" == --file && "$5" == --output-txt && "$6" == --output-file ]]
                [[ "$(head -c 4 "$4")" == RIFF ]]
                printf ' %s\n %s\n' 'Add 12' 'and 3' > "$7.txt"
                printf '%s\n' "$4" > "$(dirname "$0")/seen"
                """);
        assertTrue(executable.toFile().setExecutable(true));
        var speech = new LocalSpeechToText(executable, model);
        assertEquals("Add 12 and 3", speech.transcribe(new byte[3200]));
        Path audio = Path.of(Files.readString(seen).strip());
        assertFalse(Files.exists(audio.getParent()));
    }
}

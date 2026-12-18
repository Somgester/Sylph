package dev.somgester.sylph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class WorkModeSpeechPlaybackTest {

    @TempDir
    Path directory;

    @BeforeAll
    static void initialize() throws InterruptedException {
        FxTestSupport.initialize();
    }

    @Test
    void readsTheSelectedExplanationAndStopsWhenItCloses() throws Exception {
        var spoken = new AtomicReference<String>();
        var started = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        var scene = FxTestSupport.onFxThread(() -> new Scene(new WorkModePage(
                () -> { }, null, new WorkModeCredentials(), null, text -> {
                    spoken.set(text);
                    started.countDown();
                    try {
                        Thread.sleep(5000);
                    } catch (InterruptedException interrupted) {
                        stopped.countDown();
                        throw interrupted;
                    }
                }), 650, 450));
        try {
            FxTestSupport.onFxThread(() -> {
                scene.getRoot().applyCss();
                scene.getRoot().layout();
                ((Button) scene.lookup("#work-mode-play")).fire();
                return null;
            });
            FxTestSupport.await(() -> scene.lookup("#work-mode-line-1") != null);
            String expected = FxTestSupport.onFxThread(() -> {
                ((Button) scene.lookup("#work-mode-line-1")).fire();
                ((Button) scene.lookup("#work-mode-read-aloud")).fire();
                return ((Label) scene.lookup("#work-mode-explanation")).getText();
            });
            assertTrue(started.await(3, TimeUnit.SECONDS));
            assertEquals(expected, spoken.get());
            FxTestSupport.onFxThread(() -> {
                assertTrue(((WorkModePage) scene.getRoot()).dismissExplanation());
                return null;
            });
            assertTrue(stopped.await(3, TimeUnit.SECONDS));
        } finally {
            FxTestSupport.onFxThread(() -> {
                ((WorkModePage) scene.getRoot()).close();
                return null;
            });
        }
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void passesUtf8SpeechTextThroughStandardInput() throws Exception {
        Path executable = Files.writeString(directory.resolve("voice fixture"), """
                #!/usr/bin/env bash
                set -euo pipefail
                [[ "$1 $2 $3 $4" == "-b 1 --stdin -w" ]]
                cat > "$(dirname "$0")/spoken"
                printf '%064d' 0 > "$5"
                """);
        assertTrue(executable.toFile().setExecutable(true));
        Path audio = directory.resolve("speech.wav");
        new LocalTextToSpeech(executable).synthesize("Explain café.", audio);
        assertEquals("Explain café.", Files.readString(directory.resolve("spoken")));
        assertEquals(64, Files.size(audio));
    }
}

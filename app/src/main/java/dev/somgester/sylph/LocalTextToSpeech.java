package dev.somgester.sylph;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineEvent;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.UnsupportedAudioFileException;

final class LocalTextToSpeech {

    private final Path executable;

    LocalTextToSpeech(Path executable) {
        this.executable = executable;
    }

    static WorkModeSpeechPlayback.Voice configured() {
        String configured = System.getenv("SYLPH_TTS_EXECUTABLE");
        if (configured == null) {
            return null;
        }
        return text -> {
            try {
                new LocalTextToSpeech(Path.of(configured)).speak(text);
            } catch (InvalidPathException invalid) {
                throw new IOException("Check the configured eSpeak NG path.", invalid);
            }
        };
    }

    void speak(String text) throws IOException, InterruptedException {
        Path audio = Files.createTempFile("sylph-tts-", ".wav");
        try {
            synthesize(text, audio);
            try (var stream = AudioSystem.getAudioInputStream(audio.toFile()); var clip = AudioSystem.getClip()) {
                clip.open(stream);
                var finished = new CountDownLatch(1);
                clip.addLineListener(event -> {
                    if (event.getType() == LineEvent.Type.STOP) {
                        finished.countDown();
                    }
                });
                clip.start();
                if (!finished.await(120, TimeUnit.SECONDS)) {
                    throw new IOException("Local speech playback timed out.");
                }
            } catch (LineUnavailableException | UnsupportedAudioFileException | IllegalArgumentException invalid) {
                throw new IOException("Could not play the synthesized audio.", invalid);
            }
        } finally {
            Files.deleteIfExists(audio);
        }
    }

    void synthesize(String text, Path audio) throws IOException, InterruptedException {
        if (!executable.isAbsolute() || !Files.isRegularFile(executable) || !Files.isExecutable(executable)) {
            throw new IOException("Set an absolute path to the eSpeak NG executable.");
        }
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        Path input = Files.createTempFile("sylph-tts-", ".txt");
        try {
            Files.writeString(input, text);
            var command = new ProcessBuilder(executable.toString(), "-b", "1", "--stdin", "-w", audio.toString());
            command.environment().remove(WorkModeStream.ACCESS_TOKEN_ENV);
            var process = command.redirectInput(input.toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if (!process.waitFor(30, TimeUnit.SECONDS)) {
                    throw new IOException("Local speech synthesis timed out.");
                }
                if (process.exitValue() != 0 || Files.size(audio) < 44 || Files.size(audio) > 12_582_912) {
                    throw new IOException("eSpeak NG could not produce usable audio.");
                }
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly().waitFor();
                }
            }
        } finally {
            Files.deleteIfExists(input);
        }
    }
}

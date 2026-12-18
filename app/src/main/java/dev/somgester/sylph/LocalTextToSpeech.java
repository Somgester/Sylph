package dev.somgester.sylph;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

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
        if (!executable.isAbsolute() || !Files.isRegularFile(executable) || !Files.isExecutable(executable)) {
            throw new IOException("Set an absolute path to the eSpeak NG executable.");
        }
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        Path input = Files.createTempFile("sylph-tts-", ".txt");
        try {
            Files.writeString(input, text);
            var command = new ProcessBuilder(executable.toString(), "-b", "1", "--stdin");
            command.environment().remove(WorkModeStream.ACCESS_TOKEN_ENV);
            var process = command.redirectInput(input.toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if (!process.waitFor(120, TimeUnit.SECONDS)) {
                    throw new IOException("Local speech playback timed out.");
                }
                if (process.exitValue() != 0) {
                    throw new IOException("eSpeak NG could not play this explanation.");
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

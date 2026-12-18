package dev.somgester.sylph;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;

final class LocalSpeechToText {

    static final int SAMPLE_RATE = 16_000;

    private static final int RECORDING_SECONDS = 30;

    private static final int STARTUP_RECORDING_SECONDS = 15;

    private static final int STARTUP_SILENCE_SECONDS = 7;

    private static final int MAX_TRANSCRIPT_BYTES = 16_384;

    private static final AudioFormat FORMAT = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);

    private final Path executable;

    private final Path model;

    LocalSpeechToText(Path executable, Path model) {
        this.executable = executable;
        this.model = model;
    }

    static WorkModeVoiceInput.Speech configured() {
        return configured(false);
    }

    static WorkModeVoiceInput.Speech configured(boolean stopAfterSpeech) {
        String executable = System.getenv("SYLPH_STT_EXECUTABLE");
        String model = System.getenv("SYLPH_STT_MODEL");
        if (executable == null && model == null) {
            return null;
        }
        return (stop, processing) -> {
            if (executable == null || model == null) {
                throw new IOException("Set both SYLPH_STT_EXECUTABLE and SYLPH_STT_MODEL.");
            }
            try {
                return new LocalSpeechToText(Path.of(executable), Path.of(model))
                        .capture(stop, processing, stopAfterSpeech);
            } catch (java.nio.file.InvalidPathException invalid) {
                throw new IOException("Check the configured Whisper executable and model paths.", invalid);
            }
        };
    }

    private String capture(BooleanSupplier stop, Runnable processing, boolean stopAfterSpeech)
            throws IOException, InterruptedException {
        if (!executable.isAbsolute() || !Files.isRegularFile(executable) || !Files.isExecutable(executable)
                || !model.isAbsolute() || !Files.isRegularFile(model) || !Files.isReadable(model)) {
            throw new IOException("Set absolute paths to an executable Whisper CLI and a readable model file.");
        }
        byte[] audio = record(stop, stopAfterSpeech);
        if (audio.length == 0) {
            return "";
        }
        processing.run();
        return transcribe(audio);
    }

    private static byte[] record(BooleanSupplier stop, boolean stopAfterSpeech)
            throws IOException, InterruptedException {
        if (stop.getAsBoolean()) {
            return new byte[0];
        }
        var data = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        var speech = stopAfterSpeech ? new StartupSpeechEnd() : null;
        int seconds = stopAfterSpeech ? STARTUP_RECORDING_SECONDS : RECORDING_SECONDS;
        int maxBytes = SAMPLE_RATE * FORMAT.getFrameSize() * seconds;
        try (var microphone = AudioSystem.getTargetDataLine(FORMAT)) {
            microphone.open(FORMAT);
            microphone.start();
            long started = System.nanoTime();
            long deadline = started + TimeUnit.SECONDS.toNanos(seconds);
            long silenceDeadline = started + TimeUnit.SECONDS.toNanos(STARTUP_SILENCE_SECONDS);
            while (!stop.getAsBoolean() && System.nanoTime() < deadline && data.size() < maxBytes) {
                if (speech != null && (speech.finished()
                        || !speech.heardSpeech() && System.nanoTime() >= silenceDeadline)) {
                    break;
                }
                int count = Math.min(Math.min(buffer.length, microphone.available()), maxBytes - data.size());
                count -= count % FORMAT.getFrameSize();
                if (count == 0) {
                    Thread.sleep(20);
                } else {
                    int read = microphone.read(buffer, 0, count);
                    data.write(buffer, 0, read);
                    if (speech != null) {
                        speech.accept(buffer, read);
                    }
                }
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
            }
        } catch (IllegalArgumentException | LineUnavailableException | SecurityException unavailable) {
            throw new IOException("Could not open a microphone for voice input.", unavailable);
        }
        return speech != null && !speech.heardSpeech() ? new byte[0] : data.toByteArray();
    }

    String transcribe(byte[] audio) throws IOException, InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        Path directory = Files.createTempDirectory("sylph-speech-");
        Path wav = directory.resolve("prompt.wav");
        Path prefix = directory.resolve("transcript");
        Path output = directory.resolve("transcript.txt");
        try {
            try (var stream = new AudioInputStream(new ByteArrayInputStream(audio), FORMAT,
                    audio.length / FORMAT.getFrameSize())) {
                AudioSystem.write(stream, AudioFileFormat.Type.WAVE, wav.toFile());
            }
            var command = new ProcessBuilder(executable.toString(), "--model", model.toString(), "--file",
                    wav.toString(), "--output-txt", "--output-file", prefix.toString(), "--no-timestamps",
                    "--no-prints");
            command.environment().remove(WorkModeStream.ACCESS_TOKEN_ENV);
            var process = command.redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if (!process.waitFor(60, TimeUnit.SECONDS)) {
                    throw new IOException("Local transcription timed out.");
                }
                if (process.exitValue() != 0 || !Files.isRegularFile(output)
                        || Files.size(output) > MAX_TRANSCRIPT_BYTES) {
                    throw new IOException("Whisper CLI could not produce a transcript.");
                }
                return Files.readString(output).strip().replaceAll("\\s+", " ");
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly().waitFor();
                }
            }
        } finally {
            Files.deleteIfExists(output);
            Files.deleteIfExists(wav);
            Files.deleteIfExists(directory);
        }
    }
}

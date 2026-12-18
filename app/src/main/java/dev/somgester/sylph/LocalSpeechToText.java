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

    private static final int SAMPLE_RATE = 16_000;

    private static final int RECORDING_SECONDS = 30;

    private static final int MAX_AUDIO_BYTES = SAMPLE_RATE * 2 * RECORDING_SECONDS;

    private static final int MAX_TRANSCRIPT_BYTES = 16_384;

    private static final AudioFormat FORMAT = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);

    private final Path executable;

    private final Path model;

    LocalSpeechToText(Path executable, Path model) {
        this.executable = executable;
        this.model = model;
    }

    static WorkModeVoiceInput.Speech configured() {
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
                return new LocalSpeechToText(Path.of(executable), Path.of(model)).capture(stop, processing);
            } catch (java.nio.file.InvalidPathException invalid) {
                throw new IOException("Check the configured Whisper executable and model paths.", invalid);
            }
        };
    }

    private String capture(BooleanSupplier stop, Runnable processing) throws IOException, InterruptedException {
        if (!executable.isAbsolute() || !Files.isRegularFile(executable) || !Files.isExecutable(executable)
                || !model.isAbsolute() || !Files.isRegularFile(model) || !Files.isReadable(model)) {
            throw new IOException("Set absolute paths to an executable Whisper CLI and a readable model file.");
        }
        byte[] audio = record(stop);
        if (audio.length == 0) {
            return "";
        }
        processing.run();
        return transcribe(audio);
    }

    private static byte[] record(BooleanSupplier stop) throws IOException, InterruptedException {
        if (stop.getAsBoolean()) {
            return new byte[0];
        }
        var data = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        try (var microphone = AudioSystem.getTargetDataLine(FORMAT)) {
            microphone.open(FORMAT);
            microphone.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(RECORDING_SECONDS);
            while (!stop.getAsBoolean() && System.nanoTime() < deadline && data.size() < MAX_AUDIO_BYTES) {
                int count = Math.min(Math.min(buffer.length, microphone.available()), MAX_AUDIO_BYTES - data.size());
                count -= count % FORMAT.getFrameSize();
                if (count == 0) {
                    Thread.sleep(20);
                } else {
                    data.write(buffer, 0, microphone.read(buffer, 0, count));
                }
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
            }
        } catch (IllegalArgumentException | LineUnavailableException | SecurityException unavailable) {
            throw new IOException("Could not open a microphone for voice input.", unavailable);
        }
        return data.toByteArray();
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

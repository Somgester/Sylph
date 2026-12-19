package dev.somgester.sylph;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Owns the installed app's private, loopback-only Work Mode process. */
final class ManagedWorkMode implements AutoCloseable {

    static final String LAUNCHER_PROPERTY = "sylph.workMode.launcher";

    private final Process process;

    private final URI origin;

    private final String token;

    private ManagedWorkMode(Process process, int port, String token) {
        this.process = process;
        this.origin = URI.create("http://127.0.0.1:" + port);
        this.token = token;
    }

    static ManagedWorkMode start(Path launcher) throws IOException, InterruptedException {
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        var builder = new ProcessBuilder(launcher.toString(), "--work-mode-server", "--provider", "managed",
                "--port", "0").redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put(WorkModeStream.ACCESS_TOKEN_ENV, token);
        Process process = builder.start();
        boolean ready = false;
        try {
            var readPort = new FutureTask<>(() -> {
                try (var output = process.inputReader(StandardCharsets.US_ASCII)) {
                    return Integer.parseInt(output.readLine());
                }
            });
            Thread.startVirtualThread(readPort);
            int port = readPort.get(3, TimeUnit.SECONDS);
            if (port < 1 || port > 65535 || !process.isAlive()) {
                throw new IOException("The local Work Mode server did not start.");
            }
            ready = true;
            return new ManagedWorkMode(process, port, token);
        } catch (ExecutionException | TimeoutException failure) {
            throw new IOException("The local Work Mode server did not start.", failure);
        } finally {
            if (!ready) {
                process.destroyForcibly();
            }
        }
    }

    WorkModeStream stream(WorkModeCredentials.Provider provider) {
        return process.isAlive() ? new WorkModeStream(origin.resolve(provider.route()), token) : null;
    }

    @Override
    public void close() {
        try {
            process.getOutputStream().close();
            if (process.waitFor(700, TimeUnit.MILLISECONDS)) {
                return;
            }
        } catch (IOException ignored) {
            // Closing stdin may race with process exit.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        process.destroyForcibly();
    }
}

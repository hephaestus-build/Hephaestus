package de.tum.cit.aet.hephaestus.testconfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Runs a Node script of the test resources until it ends. The caller judges how it ended. */
public final class NodeScript {
    private NodeScript() {}

    /** @param errors what the script wrote to the standard error */
    public record Ended(int exitCode, String output, String errors) {}

    /**
     * Stops the process if it does not end within two minutes, and then fails with what it wrote.
     *
     * @param input the standard input, which can be empty
     */
    public static Ended run(Path script, byte[] input, String... arguments) throws IOException, InterruptedException {
        return run(script, input, Map.of(), arguments);
    }

    /** Supplies the image environment when a test runs a sandbox program directly. */
    public static Ended run(Path script, byte[] input, Map<String, String> environment, String... arguments)
            throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("node", script.toString()));
        command.addAll(List.of(arguments));
        Path stdin = Files.write(Files.createTempFile("node-script-", ".in"), input);
        Path output = Files.createTempFile("node-script-", ".out");
        Path errors = Files.createTempFile("node-script-", ".err");
        try {
            var builder = new ProcessBuilder(command)
                    .redirectInput(stdin.toFile())
                    .redirectOutput(output.toFile())
                    .redirectError(errors.toFile());
            builder.environment().putAll(environment);
            var process = builder.start();
            try {
                if (!process.waitFor(2, TimeUnit.MINUTES))
                    throw new IllegalStateException(script.getFileName() + " did not end within two minutes: "
                            + read(output) + System.lineSeparator() + read(errors));
                return new Ended(process.exitValue(), read(output), read(errors));
            } finally {
                process.destroyForcibly();
            }
        } finally {
            Files.deleteIfExists(stdin);
            Files.deleteIfExists(output);
            Files.deleteIfExists(errors);
        }
    }

    private static String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }
}

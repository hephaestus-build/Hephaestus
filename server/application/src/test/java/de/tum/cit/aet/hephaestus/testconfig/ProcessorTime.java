package de.tum.cit.aet.hephaestus.testconfig;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Pattern;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/**
 * Tells the build how long the test JVM ran, and how much processor time it and its PostgreSQL used. The two say how
 * many test classes a machine can run beside each other. JUnit registers this through {@code META-INF/services}.
 */
public final class ProcessorTime implements LauncherSessionListener {

    /** The file for the build, which the integration tier names. */
    static final String REPORT = "hephaestus.test.processor-time";

    private static final Pattern USED = Pattern.compile("usage_usec (\\d+)");

    @Override
    public void launcherSessionClosed(LauncherSession session) {
        String report = System.getProperty(REPORT);
        String used = report == null ? "" : PostgreSQLTestContainer.processorStatistics();
        if (report == null || used.isEmpty()) return;
        var postgres = USED.matcher(used);
        String line = "wall=%ds jvm=%ds postgres=%ss processors=%d"
                .formatted(
                        ManagementFactory.getRuntimeMXBean().getUptime() / 1_000,
                        ProcessHandle.current()
                                .info()
                                .totalCpuDuration()
                                .orElse(Duration.ZERO)
                                .toSeconds(),
                        postgres.find() ? Long.parseLong(postgres.group(1)) / 1_000_000 : "?",
                        Runtime.getRuntime().availableProcessors());
        try {
            Files.writeString(Path.of(report), line);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

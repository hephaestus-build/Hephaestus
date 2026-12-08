package de.tum.cit.aet.hephaestus.testconfig;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentSkipListMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestWatcher;

/**
 * Writes one summary of a drill, which a release rehearsal reads: {@code build/<drill>/summary.txt}. Its first line is
 * {@code PASS n/n}, or {@code FAIL} with the failing case IDs. Each case is a test method, by its name. Optional
 * {@code signal <name>=<value>} lines follow, for what a drill measures beside its verdict.
 *
 * <p>Register it as a static field with {@code @RegisterExtension}, so one summary covers the whole class.
 */
public final class DrillSummary implements TestWatcher, AfterAllCallback {

    private final String drill;
    private final Map<String, Boolean> cases = new ConcurrentSkipListMap<>();
    private final Map<String, String> signals = new ConcurrentSkipListMap<>();

    public DrillSummary(String drill) {
        if (!drill.matches("[a-z][a-z0-9-]*")) throw new IllegalArgumentException("A drill name is lower-kebab-case");
        this.drill = drill;
    }

    /** Records one measured value of the drill, such as a count that a rehearsal compares. */
    public void signal(String name, String value) {
        if (!name.matches("[a-z][a-z0-9.]*") || value.isBlank() || value.contains("\n"))
            throw new IllegalArgumentException("A signal is a dotted lower-case name and a one-line value");
        signals.put(name, value);
    }

    @Override
    public void testSuccessful(ExtensionContext context) {
        cases.put(context.getRequiredTestMethod().getName(), true);
    }

    @Override
    public void testFailed(ExtensionContext context, @Nullable Throwable cause) {
        cases.put(context.getRequiredTestMethod().getName(), false);
    }

    @Override
    public void testAborted(ExtensionContext context, @Nullable Throwable cause) {
        cases.put(context.getRequiredTestMethod().getName(), false);
    }

    @Override
    public void testDisabled(ExtensionContext context, Optional<String> reason) {
        cases.put(context.getRequiredTestMethod().getName(), false);
    }

    @Override
    public void afterAll(ExtensionContext context) {
        List<String> failed = cases.entrySet().stream()
                .filter(entry -> !entry.getValue())
                .map(Map.Entry::getKey)
                .toList();
        var lines = new ArrayList<String>();
        lines.add(
                failed.isEmpty() && !cases.isEmpty()
                        ? "PASS " + cases.size() + "/" + cases.size()
                        : "FAIL " + (cases.isEmpty() ? "no-cases" : String.join(" ", failed)));
        signals.forEach((name, value) -> lines.add("signal " + name + "=" + value));
        Path file = Path.of("build", drill, "summary.txt");
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, lines, StandardCharsets.UTF_8);
        } catch (IOException failedWrite) {
            throw new UncheckedIOException(failedWrite);
        }
    }
}

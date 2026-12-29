package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchRule;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Each line in {@code src/test/resources/architecture/<name>.txt} must match an actual violation.
 */
final class LegacyBoundaryBaseline {
    private static final Path DIRECTORY = Path.of("src/test/resources/architecture");
    private static final String ADVICE =
            "Module-boundary violations. Use or add an interface of the owner instead of a line"
                    + " (docs/contributor/system-design.mdx)."
                    + " Remove the line of one you fixed";

    private LegacyBoundaryBaseline() {}

    static void assertRuleMatches(String name, ArchRule rule, JavaClasses classes, String advice) {
        var violations = rule.evaluate(classes).getFailureReport().getDetails().stream()
                .map(detail -> detail.replaceFirst(" in \\([^()]+\\.java:[0-9]+\\)$", ""))
                .toList();
        assertMatches(name, violations, advice);
    }

    static void assertMatches(String name, Collection<String> violations) {
        assertMatches(name, violations, ADVICE);
    }

    static void assertMatches(String name, Collection<String> violations, String advice) {
        var listed = listed(name);
        var actual = new TreeSet<>(violations);
        var added = new TreeSet<>(actual);
        added.removeAll(listed);
        var fixed = new TreeSet<>(listed);
        fixed.removeAll(actual);
        assertThat(Map.of("new", added, "fixed", fixed))
                .as("%s.txt: %s", name, advice)
                .isEqualTo(Map.of("new", Set.of(), "fixed", Set.of()));
    }

    static Set<String> listed(String name) {
        try {
            List<String> lines = Files.readAllLines(DIRECTORY.resolve(name + ".txt"));
            assertThat(lines)
                    .as("The architecture debt gate must see %s.txt", name)
                    .startsWith("# debt: shrink-only");
            var listed = new TreeSet<String>();
            for (String raw : lines) {
                String line = raw.strip();
                if (line.isEmpty() || line.startsWith("#")) continue;
                // The reason belongs to the review. Compare only the violation.
                int separator = line.indexOf(" |");
                listed.add(separator < 0 ? line : line.substring(0, separator).stripTrailing());
            }
            return listed;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}

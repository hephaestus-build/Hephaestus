package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.freeze.ViolationStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Each line in {@code src/test/resources/architecture/<name>.txt} must match an actual violation.
 * The architecture debt gate checks the reason on each new or increased entry. The module ownership checks reject every
 * cross-module table or entity access that touches a mentoring module before they compare their lists.
 */
final class LegacyBoundaryBaseline {
    private static final Path DIRECTORY = Path.of("src/test/resources/architecture");

    private LegacyBoundaryBaseline() {}

    /** Count identical reports separately, but do not freeze the line numbers of existing violations. */
    static void assertRuleMatches(String name, ArchRule rule, JavaClasses classes, String advice) {
        var counts = new TreeMap<String, Integer>();
        for (String detail : rule.evaluate(classes).getFailureReport().getDetails()) {
            String key = detail.replaceFirst(" in \\([^()]+\\.java:[0-9]+\\)$", "");
            counts.merge(key, 1, Integer::sum);
        }
        assertMatches(
                name,
                counts.entrySet().stream()
                        .map(entry -> entry.getKey() + " x" + entry.getValue())
                        .toList(),
                advice);
    }

    static void assertMatches(String name, Collection<String> violations) {
        assertMatches(
                name,
                violations,
                "Module-boundary violations. Go through the owner's interface instead of adding one, and remove or"
                        + " lower the line of one you fixed");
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

    /** Whether a reference first crossed a boundary when accounts and operations split out of their former modules. */
    static boolean exposedBySplit(String module, String owner) {
        return switch (module) {
            case "accounts" -> owner.equals("core");
            case "core" -> owner.equals("accounts") || owner.equals("operations");
            case "operations" -> owner.equals("practices");
            default -> false;
        };
    }

    /** ArchUnit must never rewrite the reviewed debt lists during a test. Remove a fixed link in the same change. */
    static ViolationStore frozen(String... names) {
        var links = new TreeSet<String>();
        for (String name : names) {
            for (String link : listed(name)) {
                if (!links.add(link)) throw new IllegalStateException("Duplicate frozen link: " + link);
            }
        }
        return new ViolationStore() {
            @Override
            public void initialize(Properties properties) {}

            @Override
            public boolean contains(ArchRule rule) {
                return true;
            }

            @Override
            public List<String> getViolations(ArchRule rule) {
                return List.copyOf(links);
            }

            @Override
            public void save(ArchRule rule, List<String> remaining) {
                var fixed = new TreeSet<>(links);
                fixed.removeAll(remaining);
                throw new AssertionError("Remove fixed links from " + List.of(names) + ": " + fixed);
            }
        };
    }

    private static Set<String> listed(String name) {
        try {
            List<String> lines = Files.readAllLines(DIRECTORY.resolve(name + ".txt"));
            assertThat(lines)
                    .as("The architecture debt gate must see %s.txt", name)
                    .startsWith("# debt: shrink-only");
            var listed = new TreeSet<String>();
            for (String raw : lines) {
                String line = raw.strip();
                if (line.isEmpty() || line.startsWith("#")) continue;
                // The reason belongs to the review. Compare only the violation and its count.
                int separator = line.indexOf(" |");
                listed.add(separator < 0 ? line : line.substring(0, separator).stripTrailing());
            }
            return listed;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}

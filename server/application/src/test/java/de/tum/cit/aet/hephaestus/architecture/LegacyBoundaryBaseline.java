package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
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
 * The architecture debt gate checks the reason on each new or increased entry. It refuses every new entry in the lists of
 * the ten-owner move, so no change can add an access that touches the Mentor. One exchange is permitted: the change that
 * closes a module moves its listed uses to {@code hidden-types.txt}.
 */
final class LegacyBoundaryBaseline {
    private static final Path DIRECTORY = Path.of("src/test/resources/architecture");
    private static final String ADVICE =
            "Module-boundary violations. Use or add an interface of the owner instead of a line"
                    + " (scripts/verticals/README.md § When a list refuses an entry)."
                    + " Remove or lower the line of one you fixed";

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

    /** A use of one class by another with the count of its sites, so a listed class cannot add a call unnoticed. */
    static String counted(JavaClass source, JavaClass target) {
        long sites = source.getDirectDependenciesFromSelf().stream()
                .filter(dependency -> dependency.getTargetClass().equals(target))
                .count();
        return source.getName() + " -> " + target.getName() + " x" + Math.max(1, sites);
    }

    static void assertMatches(String name, Collection<String> violations) {
        assertMatches(name, violations, ADVICE);
    }

    /**
     * Each violation is in exactly one of the lists. Only the last one may hold a violation that touches the Mentor.
     * It is a {@code moved-*.txt} list of the ten-owner move (ADR 0188), which the debt gate lets shrink only.
     */
    static void assertMatches(List<String> names, Collection<String> violations, Collection<String> mentoring) {
        assertMatches(String.join(", ", names), listedOnce(names), violations, ADVICE);
        assertThat(mentoring)
                .as("Reach the Mentor and its entities only through its interface, and no other module's from it")
                .isSubsetOf(listed(names.getLast()));
    }

    static void assertMatches(String name, Collection<String> violations, String advice) {
        assertMatches(name, listed(name), violations, advice);
    }

    private static void assertMatches(String name, Set<String> listed, Collection<String> violations, String advice) {
        var actual = new TreeSet<>(violations);
        var added = new TreeSet<>(actual);
        added.removeAll(listed);
        var fixed = new TreeSet<>(listed);
        fixed.removeAll(actual);
        assertThat(Map.of("new", added, "fixed", fixed))
                .as("%s.txt: %s", name, advice)
                .isEqualTo(Map.of("new", Set.of(), "fixed", Set.of()));
    }

    /** ArchUnit must never rewrite the reviewed debt lists during a test. Remove a fixed link in the same change. */
    static ViolationStore frozen(String... names) {
        var links = listedOnce(List.of(names));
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

    private static Set<String> listedOnce(List<String> names) {
        var entries = new TreeSet<String>();
        for (String name : names) {
            for (String entry : listed(name)) {
                if (!entries.add(entry)) throw new IllegalStateException("Duplicate entry in " + names + ": " + entry);
            }
        }
        return entries;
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

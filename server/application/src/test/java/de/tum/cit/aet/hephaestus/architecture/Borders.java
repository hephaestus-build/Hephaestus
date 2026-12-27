package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The uses across the borders of {@link TargetModules} that must go, one file for each module below
 * {@code architecture/borders}. A line names the other module, the class, and the number of classes that use it. The line
 * of a table also names the kind of use, and its number counts the places ({@link TableUses}). A line names no package, so a class can move inside its
 * module. A test compares only the lines of its kinds. {@code scripts/check-module-borders.ts} compares the files
 * with the base of a pull request.
 */
final class Borders {
    private static final Path LISTED = Path.of("src/test/resources/architecture/borders");
    private static final Path FOUND = Path.of("build/architecture/borders");
    private static final String MARKER = "# debt: shrink-only";
    private static final Pattern LINE =
            Pattern.compile("(\\w+ \\w+(?: (?:reads|writes|database-reads|database-writes|key))?) x([1-9][0-9]*)");

    private Borders() {}

    /** A top-level class, or the table of a trigger or a foreign key, that uses another class or table. */
    record Use(String user, String used) implements Comparable<Use> {
        @Override
        public int compareTo(Use other) {
            return (user + " " + used).compareTo(other.user + " " + other.used);
        }
    }

    /**
     * The uses of each module that must go, by line. A use of a higher module always does. A use of a lower one does when
     * that module is closed, except of its contract, of the classes that it publishes by name, and of its annotations, which declare a web
     * endpoint or a role.
     */
    static Map<String, Map<String, Set<Use>>> refused(
            Collection<Use> uses, TargetModules modules, Set<String> annotations) {
        var refused = new TreeMap<String, Map<String, Set<Use>>>();
        for (Use use : uses) {
            String module = modules.moduleOf(use.user()).orElse("");
            String other = modules.moduleOf(use.used()).orElse("");
            if (module.isEmpty() || other.isEmpty() || module.equals(other)) continue;
            if (modules.isBelow(other, module)
                    && (!modules.closed().contains(other)
                            || isContract(use.used())
                            || modules.isPublished(use.used())
                            || annotations.contains(use.used()))) continue;
            String name = use.used().substring(use.used().lastIndexOf('.') + 1);
            refused.computeIfAbsent(module, key -> new TreeMap<>())
                    .computeIfAbsent(other + " " + name, key -> new TreeSet<>())
                    .add(use);
        }
        return refused;
    }

    /** A contract is the package {@code contract} directly in the package of its module. */
    private static boolean isContract(String type) {
        return type.startsWith("contract.", type.indexOf('.', BASE_PACKAGE.length() + 1) + 1);
    }

    /**
     * What is wrong with the list of one module: more uses than its line permits, and a line without a use. Fewer uses
     * than the line permits are no error, so two changes that each remove one can merge in any order while one is left.
     */
    static List<String> problems(String module, Map<String, Integer> listed, Map<String, Set<Use>> found) {
        var problems = new ArrayList<String>();
        found.forEach((line, uses) -> {
            int permitted = listed.getOrDefault(line, 0);
            if (uses.size() > permitted)
                problems.add("%s uses %s in %d places, and its list permits %d: %s"
                        .formatted(
                                module,
                                line,
                                uses.size(),
                                permitted,
                                uses.stream()
                                        .map(use -> use.user().replace(BASE_PACKAGE + ".", ""))
                                        .distinct()
                                        .collect(Collectors.joining(", "))));
        });
        listed.keySet().stream()
                .filter(line -> !found.containsKey(line))
                .forEach(line -> problems.add(module + " uses " + line + " no more: remove its line"));
        return problems;
    }

    /** Compares the uses with the lines of their kinds. The kind of a class is empty. */
    static void assertListed(TargetModules modules, Set<String> kinds, Map<String, Map<String, Set<Use>>> found) {
        var problems = new ArrayList<String>();
        for (String module : modules.order()) {
            var uses = found.getOrDefault(module, Map.of());
            var listed = new TreeMap<>(read(module));
            listed.keySet().removeIf(line -> !kinds.contains(kind(line)));
            write(module, kinds, uses);
            problems.addAll(problems(module, listed, uses));
        }
        assertThat(problems)
                .as(
                        "A module uses a lower one through its contract, and never a higher one. If the lower module needs a"
                                + " decision or data of the higher one, it declares an interface in its own package, and the"
                                + " higher module implements it. Only the owner writes a table, also in a function (docs/contributor/system-design.mdx § Module borders)."
                                + " After a rename or a removal, take the changed lines from server/application/"
                                + FOUND)
                .isEmpty();
    }

    private static String kind(String line) {
        String[] words = line.split(" ", -1);
        return words.length == 3 ? words[2] : "";
    }

    private static Map<String, Integer> read(String module) {
        Path file = LISTED.resolve(file(module));
        try {
            return Files.exists(file) ? parse(Files.readAllLines(file)) : Map.of();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    static Map<String, Integer> parse(List<String> lines) {
        var listed = new TreeMap<String, Integer>();
        for (String line : lines) {
            if (line.startsWith("#")) continue;
            var entry = LINE.matcher(line);
            if (!entry.matches()) throw new IllegalStateException("Write a module, a class and xN: " + line);
            if (listed.put(entry.group(1), Integer.valueOf(entry.group(2))) != null)
                throw new IllegalStateException("Two lines for " + entry.group(1));
        }
        return listed;
    }

    /** The file as it would be now: the lines of the other kinds stay as they are listed. */
    private static void write(String module, Set<String> kinds, Map<String, Set<Use>> uses) {
        var lines = new TreeMap<>(read(module));
        lines.keySet().removeIf(line -> kinds.contains(kind(line)));
        uses.forEach((line, places) -> lines.put(line, places.size()));
        try {
            Files.createDirectories(FOUND);
            Path file = FOUND.resolve(file(module));
            if (lines.isEmpty()) Files.deleteIfExists(file);
            else
                Files.writeString(
                        file,
                        lines.entrySet().stream()
                                .map(line -> line.getKey() + " x" + line.getValue() + "\n")
                                .collect(Collectors.joining("", MARKER + "\n", "")));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static String file(String module) {
        return module.toLowerCase(Locale.ROOT) + ".txt";
    }
}

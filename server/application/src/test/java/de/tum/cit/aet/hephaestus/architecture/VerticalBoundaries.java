package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.Source;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.freeze.FreezingArchRule;
import com.tngtech.archunit.library.freeze.ViolationStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Modulith verifies cycles, named interfaces and the declared dependencies. The owner graph also rules out
 * dependencies in the wrong direction, even when both modules agree to expose and use the contract.
 *
 * <p>Only dependencies present in bytecode count. For example, javac can copy a constant into a
 * query or a duration without retaining a reference to its owner. See the system design guide
 * for the limits of this inventory.
 */
final class VerticalBoundaries {
    private static final Map<String, Set<String>> ALLOWED = Map.ofEntries(
            entry("accounts", Set.of()),
            entry("workspaces", Set.of("accounts")),
            entry("connections", Set.of("accounts", "workspaces")),
            entry("work", Set.of("accounts", "workspaces", "connections")),
            entry("practices", Set.of("accounts", "workspaces", "work")),
            entry("agentruns", Set.of("accounts", "workspaces", "work")),
            entry("aimodels", Set.of("accounts", "workspaces", "agentruns")),
            entry("reviews", Set.of("accounts", "workspaces", "work", "connections", "practices", "agentruns")),
            entry("calibration", Set.of("accounts", "workspaces", "work", "practices", "agentruns", "reviews")),
            entry("delivery", Set.of("accounts", "workspaces", "connections", "work")),
            entry("mentor", Set.of("accounts", "workspaces", "work", "agentruns", "reviews", "delivery")),
            entry(
                    "operations",
                    Set.of(
                            "accounts",
                            "workspaces",
                            "connections",
                            "work",
                            "practices",
                            "reviews",
                            "calibration",
                            "delivery",
                            "mentor",
                            "agentruns",
                            "aimodels")));

    private static final Path STORES = Path.of("src/test/resources/architecture/verticals");
    private static final Path REPORT = Path.of("build/reports/verticals");

    private static final String MARKER = "# debt: shrink-only";

    private VerticalBoundaries() {}

    /** Standalone inventory of compiled base classes. It cannot update a reviewed store. */
    public static void main(String[] args) throws IOException {
        if (args.length != 1 || !Files.isDirectory(Path.of(args[0]))) {
            throw new IllegalArgumentException("Expected a compiled production classes directory");
        }
        var types = new ClassFileImporter().importPath(Path.of(args[0]));
        inventory(projectedNames(types), types);
    }

    static void check(ApplicationModules modules, JavaClasses types) throws IOException {
        var names = projectedNames(types);
        var inventory = inventory(names, types);
        var header = Files.readAllLines(STORES.resolveSibling("vertical-projection.txt"))
                .getFirst();
        assertThat(header.split(" \\| ", 2)[0])
                .as("Record the shared source count from counts.tsv in vertical-projection.txt")
                .isEqualTo("# shared-files: " + sharedFiles(names, types));
        for (String owner : inventory.keySet()) {
            if (types.containPackage(BASE_PACKAGE + "." + owner)) {
                var module = modules.getModuleByName(owner).orElseThrow();
                assertThat(module.getBasePackage().getName()).isEqualTo(BASE_PACKAGE + "." + owner);
                assertThat(module.isOpen()).as("Close module %s", owner).isFalse();
                if (owner.equals("accounts") || owner.equals("operations")) {
                    requireClean(owner, inventory);
                }
            }
        }

        for (String owner : inventory.keySet()) {
            var edges = Files.readAllLines(STORES.resolve(owner + ".txt"));
            assertThat(edges)
                    .startsWith(MARKER, "# scope: " + scope(types, owner))
                    .doesNotHaveDuplicates();
            frozen(names, owner, edges.subList(2, edges.size())).check(types);
        }
    }

    static void requireClean(String owner, Map<String, List<String>> inventory) {
        assertThat(inventory.get(owner)).as("%s outgoing", owner).isEmpty();
        assertThat(incoming(owner, inventory)).as("%s incoming", owner).isEmpty();
    }

    private static List<String> incoming(String owner, Map<String, List<String>> inventory) {
        return inventory.values().stream()
                .flatMap(List::stream)
                .filter(edge -> edge.contains(" -> " + owner + "."))
                .toList();
    }

    private static long sharedFiles(Map<JavaClass, String> names, JavaClasses types) {
        return types.stream()
                .filter(type -> type.getName().startsWith(BASE_PACKAGE + "."))
                .filter(type -> !type.getName().endsWith(".package-info") && !names.containsKey(type))
                .map(type -> type.getPackageName() + "."
                        + type.getSource().flatMap(Source::getFileName).orElseThrow())
                .distinct()
                .count();
    }

    private static String scope(JavaClasses types, String owner) {
        return types.containPackage(BASE_PACKAGE + "." + owner) ? "declared" : "projected";
    }

    private static Map<String, List<String>> inventory(Map<JavaClass, String> names, JavaClasses types)
            throws IOException {
        assertThat(names.values().stream().map(VerticalBoundaries::topLevel).distinct())
                .as("Inventory requires compiled classes for every owner")
                .containsExactlyInAnyOrderElementsOf(ALLOWED.keySet());
        var inventory = new TreeMap<String, List<String>>();
        Files.createDirectories(REPORT.resolve("inventory"));
        for (String owner : new TreeSet<>(ALLOWED.keySet())) {
            var edges = rule(names, owner).evaluate(types).getFailureReport().getDetails().stream()
                    .sorted()
                    .toList();
            inventory.put(owner, edges);
            var candidate = new ArrayList<>(List.of(MARKER, "# scope: " + scope(types, owner)));
            candidate.addAll(edges);
            Files.write(REPORT.resolve("inventory/" + owner + ".txt"), candidate);
        }
        var counts = new ArrayList<String>();
        counts.add("owner\tscope\tincoming\toutgoing\tshared_files");
        inventory.forEach((owner, edges) -> counts.add(owner + "\t" + scope(types, owner) + "\t"
                + incoming(owner, inventory).size() + "\t" + edges.size() + "\t"));
        counts.add("shared\tshared\t\t\t" + sharedFiles(names, types));
        Files.write(REPORT.resolve("counts.tsv"), counts);
        return inventory;
    }

    static ArchRule frozen(Map<JavaClass, String> names, String owner, List<String> edges) {
        return FreezingArchRule.freeze(rule(names, owner))
                .associateViolationLinesVia(String::equals)
                .persistIn(new FrozenEdges(owner, edges));
    }

    private static ArchRule rule(Map<JavaClass, String> names, String owner) {
        var allowed = Objects.requireNonNull(ALLOWED.get(owner));
        return classes()
                .that(describe(
                        owner + " types", type -> names.getOrDefault(type, "").startsWith(owner + ".")))
                .should(new ArchCondition<>("use only contracts in the permitted direction") {
                    private final Set<String> reported = new HashSet<>();

                    @Override
                    public void init(Collection<JavaClass> sources) {
                        reported.clear();
                    }

                    @Override
                    public void check(JavaClass source, ConditionEvents events) {
                        String origin = stableName(Objects.requireNonNull(names.get(source)));
                        var direct =
                                source.getDirectDependenciesFromSelf().stream().map(Dependency::getTargetClass);
                        // A value passed between two calls may occur only in their member signatures.
                        var signatures = source.getAccessesFromSelf().stream()
                                .flatMap(access -> access.getTarget().resolveMember().stream())
                                .map(JavaMember::getAllInvolvedRawTypes)
                                .flatMap(Set::stream);
                        Stream.concat(direct, signatures)
                                .map(JavaClass::getBaseComponentType)
                                .filter(names::containsKey)
                                .map(target -> Objects.requireNonNull(names.get(target)))
                                .filter(target ->
                                        !target.startsWith(owner + ".") && !allowed.contains(topLevel(target)))
                                .map(target -> origin + " -> " + stableName(target))
                                .filter(reported::add)
                                .forEach(edge -> events.add(SimpleConditionEvent.violated(source, edge)));
                    }
                });
    }

    private static String topLevel(String name) {
        int dot = name.indexOf('.');
        return dot < 0 ? "" : name.substring(0, dot);
    }

    // javac can renumber a switch map, anonymous class or local class on an unrelated edit.
    static String stableName(String name) {
        return name.replaceFirst("\\$[0-9].*", "");
    }

    private record Rule(String owner, String path, Pattern pattern) {
        static Rule parse(String line) {
            var fields = line.split(" \\| ", 2)[0].split(" ", 2);
            if (!ALLOWED.containsKey(fields[0]) && !fields[0].equals("-")) {
                throw new IllegalArgumentException("Unknown vertical in " + line);
            }
            String path = fields[1];
            if (path.endsWith(".java")) {
                return new Rule(fields[0], path, Pattern.compile(Pattern.quote(path.substring(0, path.length() - 5))));
            }
            String expression = Pattern.quote(path).replace("*", "\\E[^.]*\\Q");
            return new Rule(fields[0], path, Pattern.compile(expression + (path.contains("*") ? "" : "\\..+")));
        }
    }

    static final class Projection {
        private final List<Rule> rules;
        private final Set<Rule> unused;

        static Projection read() throws IOException {
            return new Projection(Files.readAllLines(STORES.resolveSibling("vertical-projection.txt")));
        }

        Projection(List<String> lines) {
            rules = lines.stream()
                    .filter(line -> !line.startsWith("#"))
                    .map(Rule::parse)
                    .toList();
            unused = new HashSet<>(rules);
        }

        Optional<String> project(String name, String file) {
            String path = name.substring(0, name.lastIndexOf('.') + 1) + file.replaceFirst("[.]java$", "");
            for (var rule : rules) {
                if (!rule.pattern().matcher(path).matches()) continue;
                unused.remove(rule);
                String owner = rule.owner();
                if (owner.equals("-")) return Optional.empty();
                String top = topLevel(name);
                return Optional.of(
                        switch (top) {
                            case "account", "workspace" -> owner + name.substring(top.length());
                            case "agent" ->
                                owner.equals("agentruns") ? owner + name.substring(top.length()) : owner + "." + name;
                            default -> owner.equals(top) ? name : owner + "." + name;
                        });
            }
            throw new AssertionError("No vertical-projection.txt rule for " + path + ".java");
        }

        void verify() {
            assertThat(unused.stream().map(Rule::path).sorted())
                    .as("Remove unused rules from vertical-projection.txt")
                    .isEmpty();
        }
    }

    // The destination binary name survives the move. Practices and Mentor already have roots, but
    // their classes still span several owners until the other ten roots arrive.
    private static Map<JavaClass, String> projectedNames(JavaClasses types) throws IOException {
        var projection = Projection.read();
        var names = new HashMap<JavaClass, String>();
        boolean moved = ALLOWED.keySet().stream().allMatch(owner -> types.containPackage(BASE_PACKAGE + "." + owner));
        for (var type : types) {
            if (!type.getName().startsWith(BASE_PACKAGE + ".") || type.getName().endsWith(".package-info")) continue;
            String name = type.getName().substring(BASE_PACKAGE.length() + 1);
            String top = topLevel(name);
            if (ALLOWED.containsKey(top) && (moved || (!top.equals("practices") && !top.equals("mentor")))) {
                names.put(type, name);
                continue;
            }
            String file = type.getSource().flatMap(Source::getFileName).orElseThrow();
            projection.project(name, file).ifPresent(target -> names.put(type, target));
        }
        projection.verify();
        assertThat(names.values())
                .as("Each projected binary name must be unique")
                .doesNotHaveDuplicates();
        return names;
    }

    private record FrozenEdges(String owner, List<String> edges) implements ViolationStore {
        @Override
        public void initialize(Properties properties) {}

        @Override
        public boolean contains(ArchRule rule) {
            return true;
        }

        @Override
        public List<String> getViolations(ArchRule rule) {
            return edges;
        }

        @Override
        public void save(ArchRule rule, List<String> remaining) {
            var fixed = new TreeSet<>(edges);
            fixed.removeAll(remaining);
            throw new AssertionError("Remove fixed edges from " + owner + ".txt: " + fixed);
        }
    }
}

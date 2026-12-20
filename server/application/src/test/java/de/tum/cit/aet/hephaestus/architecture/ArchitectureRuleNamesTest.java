package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.JavaSources.parse;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreeScanner;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.PackageMatcher;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A rule that names a package that does not exist checks nothing and still passes. ADR 0138's mentoring rules named
 * {@code learning} and {@code mentoring}, which never became modules. This
 * test reads the architecture tests and fails on a package pattern that matches no production package, and on
 * {@code allowEmptyShould(true)}, which turns off {@code archRule.failOnEmptyShould} for one rule.
 */
class ArchitectureRuleNamesTest extends HephaestusArchitectureTest {
    private static final Path RULES = Path.of("src/test/java/de/tum/cit/aet/hephaestus/architecture");

    /**
     * A rule that held for a whole module before the ten-owner move lists that module's packages one by one. These
     * packages came from another module, so the rule did not cover them.
     */
    private static final Map<String, Set<String>> FROM_ANOTHER_MODULE = Map.of(
            "agentruns", Set.of("integration", "practices"),
            "workspaces", Set.of("integration", "practices", "project", "team"));

    @Test
    void shouldNameOnlyPackagesThatExist() throws IOException {
        Set<String> packages = productionPackages();
        var missing = new TreeSet<String>();
        for (CompilationUnitTree unit : parse(ruleSources())) {
            for (String named : namedPackages(unit)) {
                if (!exists(named, packages)) missing.add(file(unit) + ": " + named);
            }
        }
        assertThat(missing)
                .as("Package patterns in architecture rules that match no production package. Name the module that"
                        + " exists, or delete the rule")
                .isEmpty();
    }

    @Test
    void shouldCoverEachNewPackageOfAModuleThatARuleListsByPackage() throws IOException {
        Set<String> packages = productionPackages();
        var uncovered = new TreeSet<String>();
        var listed = new TreeSet<String>();
        for (CompilationUnitTree unit : parse(ruleSources())) {
            for (String literal : literals(unit)) {
                for (String module : FROM_ANOTHER_MODULE.keySet()) {
                    if (listedPackages(literal, module).size() < 2) continue;
                    listed.add(module);
                    uncoveredPackages(literal, module, packages)
                            .forEach(name -> uncovered.add(file(unit) + ": " + module + "." + name));
                }
            }
        }
        assertThat(uncovered)
                .as("Add the new package to the rule that lists the packages of its module")
                .isEmpty();
        assertThat(listed)
                .as("No rule lists the packages of a module. Remove it from FROM_ANOTHER_MODULE")
                .containsExactlyInAnyOrderElementsOf(FROM_ANOTHER_MODULE.keySet());
    }

    @Test
    void shouldReportAPackageThatAListOfPackagesLeavesOut() {
        String rule = BASE_PACKAGE + ".[agentruns|agentruns.run..|agentruns.job..]";
        var packages = Set.of(
                BASE_PACKAGE + ".agentruns",
                BASE_PACKAGE + ".agentruns.run.lease",
                BASE_PACKAGE + ".agentruns.job",
                BASE_PACKAGE + ".agentruns.practices.spi",
                BASE_PACKAGE + ".agentruns.dispatch");
        assertThat(uncoveredPackages(rule, "agentruns", packages)).containsExactly("dispatch");
    }

    @Test
    void shouldLetNoRulePassOnAnEmptyMatch() throws IOException {
        var allowing = new TreeSet<String>();
        for (CompilationUnitTree unit : parse(ruleSources())) {
            if (allowsEmpty(unit)) allowing.add(file(unit));
        }
        assertThat(allowing)
                .as("allowEmptyShould(true) lets a rule pass when its subject matches nothing. Fix the subject instead")
                .isEmpty();
    }

    @Test
    void shouldReadPackagePatternsAndTheEmptyMatchAllowance() throws IOException {
        var unit = parse("""
                        package de.tum.cit.aet.hephaestus.architecture;
                        class Fixture {
                            static final String BASE_PACKAGE = "de.tum.cit.aet.hephaestus";
                            Object rule(Object rule) {
                                use(BASE_PACKAGE + ".mentoring..", "de.tum.cit.aet.hephaestus.learning..");
                                use("de.tum.cit.aet.hephaestus.integration.scm.github.", "..graphql..model..");
                                use("de.tum.cit.aet.hephaestus.mentor.spi.Gone", BASE_PACKAGE + ".mentor..");
                                return rule.allowEmptyShould(true);
                            }
                            void use(Object... values) {}
                            Object allowEmptyShould(boolean allow) { return this; }
                        }
                        """);
        assertThat(namedPackages(unit))
                .containsExactlyInAnyOrder(
                        BASE_PACKAGE + ".mentoring",
                        BASE_PACKAGE + ".learning",
                        BASE_PACKAGE + ".integration.scm.github",
                        BASE_PACKAGE + ".mentor");
        assertThat(allowsEmpty(unit)).isTrue();
        var packages = Set.of(BASE_PACKAGE + ".mentor.spi", BASE_PACKAGE + ".integration.scm.github.app");
        assertThat(exists(BASE_PACKAGE + ".mentor", packages)).isTrue();
        assertThat(exists(BASE_PACKAGE + ".integration.scm.github", packages)).isTrue();
        assertThat(exists(BASE_PACKAGE + ".mentoring", packages)).isFalse();
    }

    @Test
    void shouldMatchTheWholePatternWhenAnAlternativeContainsSubpackages() throws IOException {
        var unit = parse("""
                class Fixture {
                    String pattern = BASE_PACKAGE + ".[account..|accounts|accounts.adapter..]";
                }
                """);
        String pattern = BASE_PACKAGE + ".[account..|accounts|accounts.adapter..]";
        assertThat(namedPackages(unit)).containsExactly(pattern);
        assertThat(exists(pattern, Set.of(BASE_PACKAGE + ".accounts.adapter.signin")))
                .isTrue();
        assertThat(exists(pattern, Set.of(BASE_PACKAGE + ".accounts.internal"))).isFalse();
    }

    /**
     * The package patterns of a unit: {@code BASE_PACKAGE + ".x.."}, and a literal of a qualified name that ends in a
     * dot or holds {@code ..}. A literal of a class name is not a pattern, so a list of deleted classes stays legal.
     */
    private static Set<String> namedPackages(CompilationUnitTree unit) {
        var named = new TreeSet<String>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitBinary(BinaryTree node, Void unused) {
                if (node.getKind() == Tree.Kind.PLUS
                        && node.getLeftOperand() instanceof IdentifierTree left
                        && left.getName().contentEquals("BASE_PACKAGE")
                        && node.getRightOperand() instanceof LiteralTree right
                        && right.getValue() instanceof String suffix
                        && suffix.startsWith(".")) {
                    add(BASE_PACKAGE + suffix);
                    return null;
                }
                return super.visitBinary(node, null);
            }

            @Override
            public Void visitLiteral(LiteralTree node, Void unused) {
                if (node.getValue() instanceof String text && text.startsWith(BASE_PACKAGE + ".")) {
                    if (text.endsWith(".") || text.contains("..")) add(text);
                }
                return super.visitLiteral(node, null);
            }

            private void add(String pattern) {
                // A split package can have ".." inside an alternative. ArchUnit owns that syntax.
                if (pattern.contains("[")) {
                    named.add(pattern);
                    return;
                }
                String head = pattern.contains("..") ? pattern.substring(0, pattern.indexOf("..")) : pattern;
                head = head.endsWith(".") ? head.substring(0, head.length() - 1) : head;
                if (!head.contains("*") && head.startsWith(BASE_PACKAGE + ".")) named.add(head);
            }
        }.scan(unit, null);
        return named;
    }

    private static Set<String> uncoveredPackages(String literal, String module, Set<String> packages) {
        String base = BASE_PACKAGE + "." + module + ".";
        var uncovered = packages.stream()
                .filter(name -> name.startsWith(base))
                .map(name -> name.substring(base.length()).replaceFirst("\\..*", ""))
                .collect(Collectors.toCollection(TreeSet::new));
        uncovered.removeAll(FROM_ANOTHER_MODULE.get(module));
        uncovered.removeAll(listedPackages(literal, module));
        return uncovered;
    }

    /** The packages of a module that a pattern names with their subpackages, such as {@code agentruns.run..}. */
    private static Set<String> listedPackages(String literal, String module) {
        return Pattern.compile("(?<![a-z])" + module + "\\.([a-z]+)\\.\\.")
                .matcher(literal)
                .results()
                .map(match -> match.group(1))
                .collect(Collectors.toSet());
    }

    private static List<String> literals(CompilationUnitTree unit) {
        var literals = new ArrayList<String>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitLiteral(LiteralTree node, Void unused) {
                if (node.getValue() instanceof String text) literals.add(text);
                return super.visitLiteral(node, null);
            }
        }.scan(unit, null);
        return literals;
    }

    private static boolean allowsEmpty(CompilationUnitTree unit) {
        var found = new boolean[1];
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
                if (node.getMethodSelect() instanceof MemberSelectTree select
                        && select.getIdentifier().contentEquals("allowEmptyShould")
                        && node.getArguments().size() == 1
                        && node.getArguments().getFirst() instanceof LiteralTree literal
                        && Boolean.TRUE.equals(literal.getValue())) found[0] = true;
                return super.visitMethodInvocation(node, null);
            }
        }.scan(unit, null);
        return found[0];
    }

    private static boolean exists(String name, Set<String> packages) {
        if (name.contains("[")) return packages.stream().anyMatch(PackageMatcher.of(name)::matches);
        return packages.stream().anyMatch(known -> known.equals(name) || known.startsWith(name + "."));
    }

    private static Set<String> productionPackages() {
        return classes.stream().map(JavaClass::getPackageName).collect(Collectors.toSet());
    }

    private static String file(CompilationUnitTree unit) {
        return Path.of(unit.getSourceFile().getName()).getFileName().toString();
    }

    private static List<Path> ruleSources() throws IOException {
        try (Stream<Path> files = Files.walk(RULES)) {
            return files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> !path.getFileName().toString().equals("ArchitectureRuleNamesTest.java"))
                    .sorted()
                    .toList();
        }
    }
}

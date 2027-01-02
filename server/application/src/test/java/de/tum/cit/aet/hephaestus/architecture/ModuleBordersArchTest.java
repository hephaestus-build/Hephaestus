package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.architecture.Borders.Use;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Refuses a new use of a higher module, of a closed one outside its contract, and of the tables of one that closed only
 * them, for the ten modules of {@link TargetModules}. A use is one of a class, or of a table in the SQL of the source. The functions, the triggers
 * and the foreign keys are in {@link ForeignKeyDirectionDatabaseTest}. {@link ModulithVerificationTest} checks the packages as they are today.
 */
class ModuleBordersArchTest extends HephaestusArchitectureTest {
    private static final TargetModules MODULES = TargetModules.parse(List.of(
            "# a comment",
            "Accounts\topen",
            "Practices\tclosed",
            "Reviews\topen",
            "Mentoring\topen",
            "",
            "accounts\tAccounts",
            "mentoring\tMentoring",
            "platform\tplatform",
            "practices\tPractices",
            "practices.Client\tPractices\tpublished",
            "practices.old\tReviews",
            "practices.old.Told\tMentoring"));

    @Test
    void shouldOnlyUseLowerServerParts() throws IOException {
        var parts = ServerParts.read();
        var found = uses(classes.stream()).stream()
                .filter(parts::refuses)
                .map(ServerParts::line)
                .collect(Collectors.toCollection(TreeSet::new));
        found.addAll(parts.misplaced());
        Files.createDirectories(Path.of("build/architecture"));
        Files.write(Path.of("build/architecture/server-parts.txt"), found);
        LegacyBoundaryBaseline.assertMatches("server-parts", found);
    }

    @Test
    void shouldRefuseHigherPartsPeersAndOtherTools() throws IOException {
        var parts = ServerParts.read();
        assertThat(parts.refuses(use("reviews.checks.A", "reviews.runs.B"))).isTrue();
        assertThat(parts.refuses(use("reviews.runs.A", "reviews.checks.B"))).isFalse();
        assertThat(parts.refuses(use("operations.releases.A", "operations.health.B")))
                .isFalse();
        assertThat(parts.refuses(use("operations.releases.A", "operations.installation.B")))
                .isTrue();
        assertThat(parts.refuses(use("operations.health.A", "operations.releases.B")))
                .isTrue();
        assertThat(parts.refuses(use("profile.goals.A", "profile.preferences.B")))
                .isTrue();
        assertThat(parts.refuses(use("context.queries.A", "mentoring.sessions.B")))
                .isTrue();
        assertThat(parts.refuses(use("context.queries.A", "context.integrations.slack.queries.B")))
                .isTrue();
        assertThat(parts.refuses(use("context.integrations.github.sync.A", "context.integrations.git.queries.B")))
                .isFalse();
        assertThat(parts.refuses(use("context.integrations.git.sync.A", "context.integrations.github.queries.B")))
                .isTrue();
        assertThat(parts.refuses(use("context.integrations.slack.entities.A", "context.integrations.slack.access.B")))
                .isTrue();
    }

    @Test
    void shouldRequirePartsAndNamedModuleEntries() {
        var parts =
                ServerParts.parse(List.of("# server\tprofile\tgoals preferences\t-", "# entry\tprofile/Profiles.java"));
        var entry = Path.of("profile/Profiles.java");
        assertThat(parts.misplaced(List.of(entry, Path.of("profile/goals/Goal.java"))))
                .isEmpty();
        assertThat(parts.misplaced(List.of(entry, Path.of("profile/adapter/a/Writer.java"))))
                .containsExactly("folder profile/adapter");
        assertThatThrownBy(() -> parts.misplaced(List.of(entry, Path.of("profile/Other.java"))))
                .hasMessageContaining("Class at module root");
        assertThatThrownBy(() -> parts.misplaced(List.of())).hasMessageContaining("Remove missing module entries");
    }

    @Test
    void shouldAddNoUseAcrossABorder() throws IOException {
        Set<String> annotations = classes.stream()
                .filter(JavaClass::isAnnotation)
                .map(JavaClass::getName)
                .collect(Collectors.toSet());
        var modules = TargetModules.read();
        var refused = Borders.refused(uses(classes.stream()), modules, annotations);
        var schema = TableUses.Schema.of(ModulithVerificationTest.applicationModules(), classes);
        var tables = TableUses.inSource(TableUses.statements(classes), schema);
        TableUses.refused(tables, modules, schema)
                .forEach((module, lines) ->
                        refused.computeIfAbsent(module, key -> new TreeMap<>()).putAll(lines));
        // One violation must not hide the others.
        SoftAssertions.assertSoftly(all -> {
            all.assertThat(TableUses.acrossPlatform(tables, modules, schema))
                    .as(
                            "The platform uses no table of a module, and only the platform writes its own. If a use is gone, remove"
                                    + " it from TableUses.PLATFORM_USES")
                    .isEqualTo(TableUses.PLATFORM_USES);
            all.assertThat(tables.entrySet().stream()
                            .map(entry -> TableUses.outsideItsTool(entry.getKey(), entry.getValue()))
                            .filter(uses -> !uses.isEmpty()))
                    .as("Each integration owns its tables. A host can read the Git facts of its work")
                    .isEmpty();
            all.check(() -> Borders.assertListed(modules, Set.of("", TableUses.READS, TableUses.WRITES), refused));
        });
    }

    /** The chat source still lives under mentoring.integrations.slack.item, which belongs to Work. */
    @Test
    void shouldKeepTheReadRuleInsideWork() {
        var modules = TargetModules.read();
        var users = uses(classes.stream()).stream()
                .filter(use -> use.used().equals(ItemReadRule.class.getName()))
                .map(Use::user)
                .collect(Collectors.toSet());
        assertThat(users)
                .isNotEmpty()
                .allSatisfy(user -> assertThat(modules.moduleOf(user)).as(user).contains("Work"));
    }

    @Test
    void shouldGiveEachPackageAModuleAndEachLineAClass() {
        var modules = TargetModules.read();
        var used = new TreeSet<String>();
        var without = new TreeSet<String>();
        for (JavaClass type : classes) {
            String name = outer(type).getName();
            if (TargetModules.belongsToNoModule(name)) continue;
            modules.lineOf(name).ifPresentOrElse(used::add, () -> without.add(name));
        }
        // A generated client is not among these classes. A use of it proves that the class of its line is there.
        uses(classes.stream()).forEach(use -> modules.lineOf(use.used()).ifPresent(used::add));
        assertThat(without)
                .as("Give the package of each class a module in target-modules.tsv")
                .isEmpty();
        assertThat(modules.packages().keySet())
                .as("Remove the line of a package or class that is gone from target-modules.tsv")
                .isEqualTo(used);
    }

    @Test
    void shouldFindTheModuleOfTheNearestLine() {
        assertThat(Stream.of("practices.A", "practices.old.B", "practices.old.Told", "platform.C", "unknown.D")
                        .map(fixture -> MODULES.moduleOf(name(fixture)).orElse("none")))
                .containsExactly("Practices", "Reviews", "Mentoring", "none", "none");
    }

    @Test
    void shouldRefuseEachUseOfAHigherModule() {
        assertThat(refused(
                        use("practices.A", "mentoring.Told"),
                        use("practices.B", "mentoring.Told"),
                        use("practices.B", "mentoring.other.Told"),
                        use("practices.A", "practices.old.Told"),
                        use("practices.A", "mentoring.contract.Figures"),
                        use("practices.A", "mentoring.Audited"),
                        use("accounts.A", "practices.contract.Versions")))
                .as("also of its contract and its annotations")
                .isEqualTo(Map.of(
                        "Practices", Set.of("Mentoring Told", "Mentoring Figures", "Mentoring Audited"),
                        "Accounts", Set.of("Practices Versions")));
    }

    @Test
    void shouldRefuseAUseOfALowerModuleWhenItIsClosed() {
        assertThat(refused(
                        use("mentoring.A", "practices.Practice"),
                        use("mentoring.A", "practices.contractual.Terms"),
                        use("mentoring.A", "practices.rules.contract.Inner")))
                .isEqualTo(Map.of("Mentoring", Set.of("Practices Practice", "Practices Terms", "Practices Inner")));
        assertThat(refused(
                        use("mentoring.A", "practices.contract.Versions"),
                        use("mentoring.A", "practices.Client"),
                        use("mentoring.A", "practices.Audited"),
                        use("mentoring.A", "accounts.Account"),
                        use("mentoring.A", "platform.Clock"),
                        use("mentoring.A", "mentoring.B")))
                .as(
                        "a contract, a published class, an annotation, an open module, the platform and its own classes are free")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"practices", "practices.client", "practices.*", "practices.Client*", "Client"})
    void shouldPublishOnlyASingleClass(String name) {
        assertThatThrownBy(() -> TargetModules.parse(List.of("Practices\tclosed", name + "\tPractices\tpublished")))
                .hasMessageContaining("Publish one class, not a package or a pattern");
    }

    @Test
    void shouldNameThePlaceOfANewUseAndRefuseALineWithoutAUse() {
        var listed =
                Borders.parse(List.of("# debt: shrink-only", "Mentoring Gone", "Mentoring More", "Mentoring Fewer"));
        var found = refusedUses(
                use("practices.A", "mentoring.More"),
                use("practices.B", "mentoring.More"),
                use("practices.A", "mentoring.Fewer"),
                use("practices.A", "mentoring.New"));
        assertThat(Borders.problems("Practices", listed, found.getOrDefault("Practices", Map.of())))
                .containsExactly(
                        "Practices uses Mentoring New from practices.A",
                        "Practices uses Mentoring Gone no more: remove its line");
    }

    @Test
    void shouldReadTheUsesOfANestedClassAsUsesOfItsTopLevelClass() {
        assertThat(uses(Stream.of(classesWithTests.get(Nested.class))))
                .contains(new Use(ModuleBordersArchTest.class.getName(), SourceSql.class.getName()))
                .contains(new Use(ModuleBordersArchTest.class.getName(), Borders.class.getName()));
    }

    @SuppressWarnings({"unused", "UnusedNestedClass"}) // Read by ArchUnit only.
    private record Nested(List<Use> uses) {
        static String call(String sql) {
            return SourceSql.normalized(sql);
        }
    }

    private static Map<String, Map<String, Set<Use>>> refusedUses(Use... uses) {
        return Borders.refused(List.of(uses), MODULES, Set.of(name("practices.Audited"), name("mentoring.Audited")));
    }

    private static Map<String, Set<String>> refused(Use... uses) {
        return refusedUses(uses).entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey, module -> module.getValue().keySet()));
    }

    private static Use use(String user, String used) {
        return new Use(name(user), name(used));
    }

    private static String name(String fixture) {
        return BASE_PACKAGE + "." + fixture;
    }

    static Set<Use> uses(Stream<JavaClass> types) {
        return types.flatMap(type -> type.getDirectDependenciesFromSelf().stream()
                        .map(dependency -> new Use(
                                outer(type).getName(),
                                outer(dependency.getTargetClass()).getName())))
                .collect(Collectors.toSet());
    }

    private static JavaClass outer(JavaClass type) {
        JavaClass outer = type.getBaseComponentType();
        while (outer.getEnclosingClass().isPresent())
            outer = outer.getEnclosingClass().get();
        return outer;
    }
}

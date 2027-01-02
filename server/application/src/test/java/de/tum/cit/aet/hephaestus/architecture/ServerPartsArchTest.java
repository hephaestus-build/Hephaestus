package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.architecture.ServerParts.Use;
import de.tum.cit.aet.hephaestus.context.access.spi.ItemReadRule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;

/** Checks the same module and part declarations for compiled dependencies and SQL in the source. */
class ServerPartsArchTest extends HephaestusArchitectureTest {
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
        assertThat(parts.refuses(use("profile.ProfileChanges", "profile.reflections.OwnNote")))
                .isTrue();
        assertThat(parts.refuses(use("profile.ProfileChanges", "profile.goals.LearningGoal")))
                .isFalse();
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
    void shouldRemoveFilesThatHaveLeftTheirOldPackages() {
        var root = Path.of("src/main/java", BASE_PACKAGE.replace('.', '/'));

        Map.of(
                        "review-cases",
                        "reviews/",
                        "learning-workflows",
                        "learning/",
                        "mentoring-slack",
                        "mentoring/integrations/slack/")
                .forEach((list, prefix) -> assertThat(LegacyBoundaryBaseline.listed(list))
                        .allSatisfy(name -> {
                            assertThat(name).startsWith(prefix).endsWith(".java");
                            assertThat(root.resolve(name)).isRegularFile();
                        }));
    }

    @Test
    void shouldRejectInvalidRowsAndRequireDirectDependencies() {
        var root = "first\t-\tFirst";
        for (var row : List.of(
                root,
                "# comment",
                "bad\tfirst\t",
                "bad\tfirst\tBad\textra",
                "second\tunknown\tSecond",
                "second\tsecond\tSecond",
                "first/part\t-\tBad",
                "second\tfirst  first\tBad")) {
            assertThatThrownBy(() -> ServerParts.parse(List.of(root, row))).isInstanceOf(IllegalStateException.class);
        }
        var modules = ServerParts.parse(List.of(root, "second\tfirst\tSecond", "third\tsecond\tThird"));
        assertThat(modules.isBelow("first", "third")).isFalse();
        assertThat(modules.isBelow("second", "third")).isTrue();
    }

    @Test
    void shouldRequirePartsAndNamedModuleEntries() {
        var parts = ServerParts.parse(List.of(
                "profile\t-\tProfile", "profile/goals\tprofile\tGoals", "profile/Profiles.java\tprofile\tEntry"));
        var entry = Path.of("profile/Profiles.java");
        assertThat(parts.misplaced(List.of(entry, Path.of("profile/goals/Goal.java"))))
                .isEmpty();
        assertThat(parts.misplaced(List.of(entry, Path.of("profile/adapter/a/Writer.java"))))
                .containsExactly("folder profile/adapter");
        for (String folder : List.of("util", "goals/util", "goals/model/utils")) {
            assertThatThrownBy(() -> parts.misplaced(List.of(entry, Path.of("profile", folder, "Extra.java"))))
                    .hasMessageContaining("Folder by implementation type");
        }
        assertThatThrownBy(() -> parts.misplaced(List.of(entry, Path.of("profile/Other.java"))))
                .hasMessageContaining("Class at module root");
        assertThatThrownBy(() -> parts.misplaced(List.of())).hasMessageContaining("Remove missing module entries");
    }

    @Test
    void shouldUseOnlyTheTablesOfTheOwningModule() throws IOException {
        var modules = ServerParts.read();
        var schema = TableUses.Schema.of(ModulithVerificationTest.applicationModules(), classes);
        var tables = TableUses.inSource(TableUses.statements(classes), schema);
        var refused = TableUses.refused(tables, modules, schema);
        var lines = TableUses.violations(refused);
        Files.createDirectories(Path.of("build/architecture"));
        Files.write(Path.of("build/architecture/server-tables.txt"), lines);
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
            all.check(() -> LegacyBoundaryBaseline.assertMatches("server-tables", lines));
        });
    }

    @Test
    void shouldKeepTheReadRuleInsideContext() throws IOException {
        var modules = ServerParts.read();
        var users = uses(classes.stream()).stream()
                .filter(use -> use.used().equals(ItemReadRule.class.getName()))
                .map(Use::user)
                .collect(Collectors.toSet());
        assertThat(users).isNotEmpty().allSatisfy(user -> {
            if (user.equals(name("mentoring.integrations.slack.item.ThreadItemSource"))) {
                assertThat(LegacyBoundaryBaseline.listed("mentoring-slack"))
                        .contains("mentoring/integrations/slack/item/ThreadItemSource.java");
            } else {
                assertThat(modules.moduleOf(user)).as(user).contains("context");
            }
        });
    }

    @Test
    void shouldNameEachModuleAndCoverEveryPackage() throws IOException {
        var parts = ServerParts.read();
        var owners = classes.stream()
                .map(type -> outer(type).getName())
                .filter(name ->
                        name.startsWith(BASE_PACKAGE + ".") && name.indexOf('.', BASE_PACKAGE.length() + 1) >= 0)
                .map(name -> parts.ownerOf(name).orElseThrow(() -> new IllegalStateException(name)))
                .collect(Collectors.toSet());
        assertThat(owners).isEqualTo(parts.allowed().keySet());
    }

    @Test
    void shouldKeepAllModulesClosed() {
        var modules = ModulithVerificationTest.applicationModules();
        assertThat(modules.stream().filter(ApplicationModule::isOpen)).isEmpty();
    }

    @Test
    void shouldReadTheUsesOfANestedClassAsUsesOfItsTopLevelClass() {
        assertThat(uses(Stream.of(classesWithTests.get(Nested.class))))
                .contains(new Use(ServerPartsArchTest.class.getName(), SourceSql.class.getName()))
                .contains(new Use(ServerPartsArchTest.class.getName(), ServerParts.class.getName()));
    }

    @SuppressWarnings({"unused", "UnusedNestedClass"}) // Read by ArchUnit only.
    private record Nested(List<Use> uses) {
        static String call(String sql) {
            return SourceSql.normalized(sql);
        }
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

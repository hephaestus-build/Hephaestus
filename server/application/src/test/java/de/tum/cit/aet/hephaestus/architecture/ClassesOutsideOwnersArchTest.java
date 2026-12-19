package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * A new class belongs to one of the twelve owners of ADR 0188. {@code classes-outside-owners.txt} holds how many classes
 * each package outside them still has, and it only shrinks. A provider adapter has its own list,
 * {@code adapters-outside-owners.txt}. Most owners may not use a provider's module, so a new adapter that needs one stays
 * next to it and gives its reason in the list.
 */
class ClassesOutsideOwnersArchTest extends HephaestusArchitectureTest {
    private static final Path SOURCES = Path.of("src/main/java/de/tum/cit/aet/hephaestus");
    private static final Set<String> OWNERS = Set.of(
            "accounts",
            "agentruns",
            "aimodels",
            "calibration",
            "connections",
            "delivery",
            "mentor",
            "operations",
            "practices",
            "reviews",
            "work",
            "workspaces");

    @Test
    void shouldAddNoClassOutsideTheTwelveOwners() throws IOException {
        assertThat(OWNERS)
                .as("Each owner is a package")
                .allSatisfy(owner -> assertThat(SOURCES.resolve(owner)).isDirectory());
        try (var files = Files.walk(SOURCES)) {
            var sources = files.map(SOURCES::relativize).toList();
            LegacyBoundaryBaseline.assertMatches(
                    "classes-outside-owners",
                    counted(sources, holder -> !isAdapter(holder)),
                    "Put a new class into the owner that decides its rule (ADR 0188)."
                            + " Lower the count of a package that lost a class");
            LegacyBoundaryBaseline.assertMatches(
                    "adapters-outside-owners",
                    counted(sources, ClassesOutsideOwnersArchTest::isAdapter),
                    "Put a new adapter into the owner of its contract (ADR 0188). If it needs a class of the provider's"
                            + " module, raise the count and give the reason. Lower the count of a package that lost a"
                            + " class");
        }
    }

    @Test
    void shouldCountEachClassOutsideTheOwnersInOneList() {
        var files = List.of(
                Path.of("Application.java"),
                Path.of("core/audit/AuditRow.java"),
                Path.of("core/audit/AuditLog.java"),
                Path.of("core/audit/package-info.java"),
                Path.of("integration/core/Registry.java"),
                Path.of("integration/slack/SlackClient.java"),
                Path.of("integration/discord/package-info.java"),
                Path.of("integration/discord/DiscordClient.java"),
                Path.of("util/Strings.java"),
                Path.of("work/Item.java"));

        assertThat(counted(files, holder -> !isAdapter(holder)))
                .containsExactlyInAnyOrder("(root) x1", "core.audit x2", "integration.core x1", "util x1");
        assertThat(counted(files, ClassesOutsideOwnersArchTest::isAdapter))
                .containsExactlyInAnyOrder("integration.discord x1", "integration.slack x1");
    }

    private static Collection<String> counted(List<Path> files, Predicate<String> listed) {
        Map<String, Integer> classes = new TreeMap<>();
        for (Path file : files) {
            String name = file.getFileName().toString();
            if (!name.endsWith(".java") || name.equals("package-info.java")) continue;
            String holder = Optional.ofNullable(file.getParent())
                    .map(parent -> parent.toString().replace('/', '.'))
                    .orElse("(root)");
            if (!OWNERS.contains(holder.split("\\.", 2)[0]) && listed.test(holder)) {
                classes.merge(holder, 1, Integer::sum);
            }
        }
        return classes.entrySet().stream()
                .map(entry -> entry.getKey() + " x" + entry.getValue())
                .toList();
    }

    /** Whether the package is in a provider's module. {@code integration.core} is the framework below the adapters. */
    private static boolean isAdapter(String holder) {
        return holder.startsWith("integration.") && !(holder + ".").startsWith("integration.core.");
    }
}

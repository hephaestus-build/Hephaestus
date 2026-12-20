package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.accounts.core.auth.export.AccountExport;
import jakarta.persistence.Entity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;

/**
 * A module reaches another module's persistence only through that module's interface (ADR 0099). This covers entities
 * too, so no JPA association crosses a module (ADR 0138). Main's earlier entity uses are listed in
 * {@code legacy-entity-uses.txt} by class and entity, with the count of their dependency sites. The ten-owner move
 * (ADR 0188) exposed the uses in {@code moved-entity-uses.txt} and {@code moved-repository-uses.txt}. Only these lists may
 * hold an edge that touches a mentoring module, and no change can extend them. The code-host adapters use the shared
 * SCM mirror's repositories and entities ({@link SharedMirror}).
 */
class RepositoryOwnershipArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldReachNoRepositoryOfAnotherModule() {
        var modules = ModulithVerificationTest.applicationModules();
        var violations = new ArrayList<String>();
        for (var module : modules) {
            String source = module.getIdentifier().toString();
            module.getDirectDependencies(modules).stream().forEach(dependency -> {
                String target = dependency.getTargetModule().getIdentifier().toString();
                // A DTO named Repository is not a Spring Data repository.
                if (!source.equals(target)
                        && !SharedMirror.allows(source, target)
                        && dependency.getTargetType().isAssignableTo(Repository.class)) {
                    violations.add(
                            LegacyBoundaryBaseline.counted(dependency.getSourceType(), dependency.getTargetType()));
                }
            });
        }
        LegacyBoundaryBaseline.assertMatches(
                "moved-repository-uses",
                violations,
                "Reach another module's persistence through its interface, such as a port in its spi package, and remove"
                        + " the line of a use that is gone");
    }

    @Test
    void shouldUseNoEntityOfAnotherModule() {
        var modules = ModulithVerificationTest.applicationModules();
        var uses = new EntityUses();
        for (var module : modules) {
            uses.scan(
                    module.getBasePackage().stream().toList(),
                    type -> modules.getModuleByType(type)
                            .map(owner -> owner.getIdentifier().toString()));
        }
        LegacyBoundaryBaseline.assertMatches(
                List.of("legacy-entity-uses", "moved-entity-uses"), counted(uses.counts), counted(uses.mentoring));
    }

    @Test
    void shouldCountEachUseOfAForeignEntityAndRefuseOneAcrossAMentoringEdge() {
        var fixtures = List.of(classesWithTests.get(TwoUses.class), classesWithTests.get(OneUse.class));
        var acrossMentoring = new EntityUses();
        acrossMentoring.scan(
                fixtures, type -> Optional.of(type.equals(AccountExport.class.getName()) ? "mentor" : "practices"));
        assertThat(acrossMentoring.mentoring.keySet())
                .containsExactlyInAnyOrder(
                        TwoUses.class.getName() + " -> " + AccountExport.class.getName(),
                        OneUse.class.getName() + " -> " + AccountExport.class.getName());

        var legacy = new EntityUses();
        legacy.scan(fixtures, type -> Optional.of(type.equals(AccountExport.class.getName()) ? "practices" : "agent"));
        assertThat(legacy.mentoring).isEmpty();
        assertThat(legacy.counts.get(TwoUses.class.getName() + " -> " + AccountExport.class.getName()))
                .as("a second use raises the count, so the baseline line no longer matches")
                .isGreaterThan(
                        legacy.counts.getOrDefault(OneUse.class.getName() + " -> " + AccountExport.class.getName(), 0));
    }

    /** A reason in an earlier list must not let a use of the Mentor through: only the list that no change can extend may. */
    @Test
    void shouldRefuseAUseOfTheMentorThatOnlyAnEarlierListHolds() {
        var earlier = LegacyBoundaryBaseline.listed("legacy-entity-uses");
        var moved = LegacyBoundaryBaseline.listed("moved-entity-uses");
        var all = Stream.concat(earlier.stream(), moved.stream()).toList();
        var lists = List.of("legacy-entity-uses", "moved-entity-uses");
        LegacyBoundaryBaseline.assertMatches(lists, all, moved);
        assertThatThrownBy(() -> LegacyBoundaryBaseline.assertMatches(
                        lists, all, List.of("accounts.Reader -> mentor.conversation.Entry x1")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Reach the Mentor");
    }

    /** The uses of another module's entities, by class and entity, each with the count of its dependency sites. */
    private static final class EntityUses {
        private final Map<String, Integer> counts = new TreeMap<>();
        private final Map<String, Integer> mentoring = new TreeMap<>();

        void scan(List<JavaClass> types, Function<String, Optional<String>> moduleOf) {
            for (JavaClass type : types) {
                String source = moduleOf.apply(type.getName()).orElse("");
                // Each dependency is one site: a field, a signature, a call or an access.
                for (Dependency dependency : type.getDirectDependenciesFromSelf()) {
                    JavaClass entity = dependency.getTargetClass();
                    if (!entity.isAnnotatedWith(Entity.class)) continue;
                    String target = moduleOf.apply(entity.getName()).orElse(source);
                    if (target.equals(source) || SharedMirror.allows(source, target)) continue;
                    String use = type.getName() + " -> " + entity.getName();
                    counts.merge(use, 1, Integer::sum);
                    if (MentoringModules.touches(source, target)) mentoring.merge(use, 1, Integer::sum);
                }
            }
        }
    }

    private static List<String> counted(Map<String, Integer> uses) {
        return uses.entrySet().stream()
                .map(use -> use.getKey() + " x" + use.getValue())
                .toList();
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class TwoUses {
        private @Nullable AccountExport row;

        @Nullable
        AccountExport read(AccountExport other) {
            return row == null ? other : row;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class OneUse {
        void read(AccountExport row) {}
    }
}

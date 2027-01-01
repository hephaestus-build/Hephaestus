package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaMethodReference;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredDiscussions;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.LabelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceScopedTables;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Table;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.core.support.AbstractRepositoryMetadata;
import org.springframework.data.repository.query.Param;

/**
 * Workspaces share the provider's rows ({@link WorkspaceScopedTables#MIRROR_TABLES}), so the id of such a row proves
 * nothing about the workspace that names it. A query that takes the workspace resolves an id from a request (ADR 0206
 * rule 6).
 * Every other lookup that takes no workspace is listed in {@code mirror-row-lookups.txt} with the origin of its key.
 *
 * <p>A lookup is a call or a method reference to a repository of a mirror entity or to {@link StoredWorkReader}, or {@code find} and
 * {@code getReference} of the {@code EntityManager} with a mirror entity. A repository method that takes the workspace
 * is not one. The rule trusts the name of that parameter, so review checks that the query uses it. A write of an entity
 * that the caller already holds is not one either.
 *
 * <p>The rule passes over the provider adapters, which key on what the provider sent. They hold no workspace endpoint.
 * It does not see a mirror row that the repository of another entity reads, a query that a class builds itself, a walk
 * from one row to another, or a second lookup from a method that has a line for the same one.
 */
class MirrorRowLookupArchTest extends HephaestusArchitectureTest {
    private static final Path LIST = Path.of("src/test/resources/architecture/mirror-row-lookups.txt");
    private static final Set<String> KEY_ORIGINS = Set.of("HELD", "CHECKED", "NO_REQUEST");
    private static final String BASE = ArchitectureTestConstants.BASE_PACKAGE + ".";
    /**
     * The folders below {@code integrations.<tool>}. The classes of that package itself answer readers of other code, and
     * {@code people} and {@code gitlab.monitoring} answer requests of a workspace, so the rule covers them.
     */
    private static final Pattern ADAPTERS = Pattern.compile(
            Pattern.quote(BASE)
                    + "context\\.integrations\\.git(?:hub|lab)\\.(?:entities\\.items\\.(?!monitoring\\.)[a-z]+|entities\\.actors|sync\\.(?:jobs|webhooks(?!\\.ingress))|privacy|declaration)\\..+");

    private static final Set<String> ENTITY_WRITES = Set.of(
            "save", "saveAll", "saveAndFlush", "saveAllAndFlush", "delete", "deleteAll", "deleteAllInBatch", "flush");
    private static final Set<String> WORKSPACE_PARAMETERS = Set.of("workspace", "workspaceId");

    @Test
    void shouldResolveASharedRowThroughTheWorkspaceOrNameTheOriginOfItsKey() {
        var lookups = new TreeSet<String>();
        for (JavaClass caller : classes)
            if (!inAdapter(caller) && !answersStoredWork(caller)) lookups.addAll(lookups(caller));

        var listed = listed();
        var unlisted = new TreeSet<>(lookups);
        unlisted.removeAll(listed);
        var stale = new TreeSet<>(listed);
        stale.removeAll(lookups);
        assertThat(Map.of("unlisted", unlisted, "stale", stale))
                .as(
                        "Lookups of shared provider rows without a workspace against %s. Resolve an id from a request"
                                + " with a query that takes the workspace. List another lookup with %s and the origin of its key",
                        LIST, KEY_ORIGINS)
                .isEqualTo(Map.of("unlisted", Set.of(), "stale", Set.of()));
    }

    @Test
    void shouldHoldNoWorkspaceEndpointInAnAdapter() {
        assertThat(classes.stream()
                        .filter(MirrorRowLookupArchTest::inAdapter)
                        .filter(type -> type.isAnnotatedWith(WorkspaceScopedController.class))
                        .map(JavaClass::getName))
                .as("the rule passes over the adapters, so no request may name a workspace there")
                .isEmpty();
    }

    @Test
    void shouldSeeEveryFormOfALookup() {
        JavaClasses fixtures = new ClassFileImporter().importClasses(Lookups.class);

        assertThat(lookups(fixtures.get(Lookups.class)))
                .containsExactlyInAnyOrder(
                        "architecture.MirrorRowLookupArchTest$Lookups#inherited -> TeamRepository#findById",
                        "architecture.MirrorRowLookupArchTest$Lookups#declared -> TeamRepository#findWithMembershipsById",
                        "architecture.MirrorRowLookupArchTest$Lookups#byParent -> LabelRepository#findAllByRepository_Id",
                        "architecture.MirrorRowLookupArchTest$Lookups#referenced -> CrudRepository#findById",
                        "architecture.MirrorRowLookupArchTest$Lookups#ofAnyTool -> StoredWorkReader#change",
                        "architecture.MirrorRowLookupArchTest$Lookups#persistenceContext -> EntityManager#find");
    }

    /** The lookups of {@code caller}, as {@code <class>#<method> -> <repository>#<method>}. */
    private static Set<String> lookups(JavaClass caller) {
        var lookups = new TreeSet<String>();
        if (caller.isAssignableTo(Repository.class)) return lookups;
        Stream.<JavaCodeUnitAccess<?>>concat(
                        caller.getMethodCallsFromSelf().stream(), caller.getMethodReferencesFromSelf().stream())
                .filter(access -> isRepositoryLookup(access) || isInheritedReference(access) || isEntityLookup(access))
                .forEach(access -> lookups.add(caller.getName().substring(BASE.length()) + "#"
                        + access.getOrigin().getName() + " -> "
                        + access.getTargetOwner().getSimpleName() + "#"
                        + access.getName()));
        return lookups;
    }

    private static boolean isRepositoryLookup(JavaCodeUnitAccess<?> access) {
        JavaClass owner = access.getTargetOwner();
        if (!isMirrorRepository(owner)) return false;
        var target = target(owner.reflect(), access);
        if (ENTITY_WRITES.contains(target.getName())
                && !target.getDeclaringClass().getName().startsWith(BASE)) return false;
        return Arrays.stream(target.getParameters())
                .map(MirrorRowLookupArchTest::name)
                .noneMatch(WORKSPACE_PARAMETERS::contains);
    }

    /**
     * The bytecode of {@code teams::findById} names Spring Data's interface that declares the method and not {@code teams}.
     * It counts as a lookup if its class uses the repository of a mirror entity.
     */
    private static boolean isInheritedReference(JavaCodeUnitAccess<?> access) {
        JavaClass owner = access.getTargetOwner();
        return access instanceof JavaMethodReference
                && owner.isAssignableTo(Repository.class)
                && !owner.getName().startsWith(BASE)
                && !ENTITY_WRITES.contains(access.getName())
                && access.getOriginOwner().getDirectDependenciesFromSelf().stream()
                        .anyMatch(dependency -> isMirrorRepository(dependency.getTargetClass()));
    }

    /** The rows that a tool answers {@link StoredWorkReader} with. The rule covers each caller of the reader instead. */
    private static boolean answersStoredWork(JavaClass type) {
        return type.isEquivalentTo(StoredWorkReader.class)
                || type.isAssignableTo(ToolStoredWork.class)
                || type.isAssignableTo(ToolStoredDiscussions.class)
                || type.isAssignableTo(ToolStoredRepositories.class);
    }

    private static boolean isMirrorRepository(JavaClass type) {
        if (type.isEquivalentTo(StoredWorkReader.class)) return true;
        return type.isInterface()
                && type.isAssignableTo(Repository.class)
                && type.getName().startsWith(BASE)
                && isMirror(
                        AbstractRepositoryMetadata.getMetadata(type.reflect()).getDomainType());
    }

    private static boolean isEntityLookup(JavaCodeUnitAccess<?> access) {
        return access.getTargetOwner().isAssignableTo(EntityManager.class)
                && Set.of("find", "getReference").contains(access.getName())
                && access.getOrigin().getReferencedClassObjects().stream()
                        .anyMatch(type -> isMirror(type.getRawType().reflect()));
    }

    private static Method target(Class<?> repository, JavaCodeUnitAccess<?> access) {
        var parameters = access.getTarget().getRawParameterTypes().stream()
                .map(JavaClass::getName)
                .toList();
        return Arrays.stream(repository.getMethods())
                .filter(method -> method.getName().equals(access.getName()))
                .filter(method -> Arrays.stream(method.getParameterTypes())
                        .map(Class::getName)
                        .toList()
                        .equals(parameters))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No method for " + access.getDescription()));
    }

    private static String name(Parameter parameter) {
        return Optional.ofNullable(parameter.getAnnotation(Param.class))
                .map(Param::value)
                .orElseGet(parameter::getName);
    }

    /** Whether {@code type} or the entity that it extends, as PullRequest extends Issue, has a mirror table. */
    private static boolean isMirror(@Nullable Class<?> type) {
        for (Class<?> entity = type; entity != null; entity = entity.getSuperclass()) {
            Table table = entity.getDeclaredAnnotation(Table.class);
            if (table != null) {
                String name = table.name().replace("\"", ""); // "group" is a word of SQL, so its entity quotes it
                return WorkspaceScopedTables.MIRROR_TABLES.contains(
                        table.schema().isEmpty() ? name : table.schema() + "." + name);
            }
        }
        return false;
    }

    private static boolean inAdapter(JavaClass type) {
        return ADAPTERS.matcher(type.getName()).matches();
    }

    private static Set<String> listed() {
        try {
            var listed = new TreeSet<String>();
            for (String line : Files.readAllLines(LIST)) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var parts = line.split(" \\| ", 2);
                var origin = parts[parts.length - 1].split(" ", 2);
                assertThat(parts.length == 2 && origin.length == 2 && KEY_ORIGINS.contains(origin[0]))
                        .as("%s: <class>#<method> -> <repository>#<method> | <%s> <reason>", line, KEY_ORIGINS)
                        .isTrue();
                assertThat(listed.add(parts[0])).as("listed once: %s", line).isTrue();
            }
            return listed;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** One lookup of each form, then the calls that are none. Nothing here runs. */
    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Lookups {
        Optional<Team> inherited(TeamRepository teams, long id) {
            return teams.findById(id);
        }

        Optional<Team> declared(TeamRepository teams, long id) {
            return teams.findWithMembershipsById(id);
        }

        int byParent(LabelRepository labels, long repositoryId) {
            return labels.findAllByRepository_Id(repositoryId).size();
        }

        Stream<Optional<Team>> referenced(TeamRepository teams, Stream<Long> ids) {
            return ids.map(teams::findById);
        }

        boolean ofAnyTool(StoredWorkReader stored, long id) {
            return stored.change(id).isPresent();
        }

        @Nullable
        Team persistenceContext(EntityManager entities, long id) {
            return entities.find(Team.class, id);
        }

        boolean scoped(RepositoryRepository repositories, long workspaceId, long id) {
            return repositories.isMonitored(workspaceId, id);
        }

        void written(TeamRepository teams, Team team) {
            teams.save(team);
        }
    }
}

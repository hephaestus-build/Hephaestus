package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.HostScope;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionController;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.MappedSuperclass;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.RepositoryDefinition;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;

/**
 * What a module may publish to the others (ADR 0188 § Published interfaces). Modulith checks that a caller uses only
 * published types. It does not check what a module publishes. The platform is not a module, so this rule passes over it.
 */
class PublishedTypesArchTest extends HephaestusArchitectureTest {
    private static final String ADVICE =
            "A module publishes only interfaces, records, enums, annotations and exceptions (ADR 0188 § Published"
                    + " interfaces). Do not add a line. Move the type to a subpackage without @NamedInterface, or remove"
                    + " the annotation from the type. An annotated type also publishes the types in its public methods"
                    + " and constructors, unless it sets propagate = false. If another module needs it, publish what"
                    + " that module asks for: a small record for facts from an entity, a repository, a projection or a"
                    + " stored JSON type, and an interface for a Spring bean or a class. No module calls a controller."
                    + " Remove the line of a type that you fixed";

    /**
     * The declared types of the JSON columns, not the types inside them. An enum there is stored as in a plain column,
     * so it stays a value.
     */
    private static final Set<String> STORED_AS_JSON = classes.stream()
            .flatMap(type -> type.getFields().stream())
            .filter(field -> field.tryGetAnnotationOfType(JdbcTypeCode.class)
                    .filter(code -> code.value() == SqlTypes.JSON)
                    .isPresent())
            .flatMap(field -> field.getType().getAllInvolvedRawTypes().stream())
            .filter(type -> !type.isEnum())
            .map(JavaClass::getName)
            .collect(Collectors.toSet());

    /** The interfaces that Spring Data implements over a row. A record that a query fills is a value. */
    private static final Set<String> PROJECTIONS = projections();

    @Test
    void shouldPublishOnlyContractsAndValues() {
        LegacyBoundaryBaseline.assertMatches(
                "published-types",
                published()
                        .filter(PublishedTypesArchTest::isVisible)
                        .flatMap(type -> refusal(type).map(kind -> type.getName() + " is " + kind).stream())
                        .collect(Collectors.toSet()),
                ADVICE);
    }

    @Test
    void shouldReadPublishedPackagesPublishedTypesAndBasePackages() {
        assertThat(published().map(JavaClass::getName))
                .contains(ConnectionStrategy.class.getName(), HostScope.class.getName(), Workspace.class.getName())
                .doesNotContain(ConnectionService.class.getName());
    }

    @Test
    void shouldRefuseWhatCarriesTheOwnersImplementation() {
        assertThat(refusalOf(Connection.class)).contains("an entity");
        assertThat(refusalOf(Membership.Id.class)).contains("a part of an entity");
        assertThat(refusalOf(ConnectionRepository.class)).contains("a repository");
        assertThat(refusalOf(Lookup.class)).contains("a repository");
        assertThat(refusalOf(WorkspaceRepository.PersonalSpaceRow.class)).contains("a projection");
        assertThat(refusalOf(ConnectionConfig.class)).contains("a stored JSON type");
        assertThat(refusalOf(ConnectionController.class)).contains("a controller");
        assertThat(refusalOf(ConnectionService.class)).contains("a Spring bean");
        assertThat(refusalOf(WebhookProperties.class)).contains("a Spring bean");
        assertThat(refusalOf(Helper.class)).contains("a class");
    }

    @Test
    void shouldAcceptContractsAndValues() {
        assertThat(Stream.of(Contract.class, Fact.class, Choice.class, WorkspaceScopedController.class, Refused.class)
                        .map(PublishedTypesArchTest::refusalOf))
                .containsOnly(Optional.empty());
    }

    @Test
    void shouldFindTheProjectionsThatSpringDataFills() {
        Set<JavaClass> found = new HashSet<>();
        addProjections(classesWithTests.get(Queries.class), found);
        assertThat(found).containsExactlyInAnyOrder(classesWithTests.get(Row.class), classesWithTests.get(Part.class));
    }

    interface Queries {
        Optional<Row> findRow();

        default Contract asContract() {
            return new Contract() {};
        }
    }

    interface Row {
        Part getPart();
    }

    interface Part {}

    private static final class Helper {}

    @RepositoryDefinition(domainClass = Workspace.class, idClass = Long.class)
    private interface Lookup {}

    interface Contract {}

    private record Fact(String value) {}

    private enum Choice {}

    private static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private static Stream<JavaClass> published() {
        return ModulithVerificationTest.applicationModules().stream()
                .filter(module -> !module.getIdentifier().toString().equals("platform"))
                .flatMap(module -> module.getNamedInterfaces().stream())
                .flatMap(named -> named.asJavaClasses());
    }

    /** Java hides a member of a package-private type, also when the member itself is public. */
    private static boolean isVisible(JavaClass type) {
        return type.getEnclosingClass()
                .map(outer -> outer.getModifiers().contains(JavaModifier.PUBLIC) && isVisible(outer))
                .orElse(true);
    }

    private static boolean isRepository(JavaClass type) {
        return type.isAssignableTo(Repository.class) || type.isAnnotatedWith(RepositoryDefinition.class);
    }

    private static Set<String> projections() {
        Set<JavaClass> found = new HashSet<>();
        classes.stream().filter(PublishedTypesArchTest::isRepository).forEach(type -> addProjections(type, found));
        return found.stream().map(JavaClass::getName).collect(Collectors.toSet());
    }

    /** A getter of a projection can return another one. Java code implements a default method, not Spring Data. */
    private static void addProjections(JavaClass type, Set<JavaClass> found) {
        type.getAllMethods().stream()
                .filter(method -> method.getModifiers().contains(JavaModifier.ABSTRACT))
                .flatMap(method -> method.getReturnType().getAllInvolvedRawTypes().stream())
                .filter(returned ->
                        returned.isInterface() && returned.getPackageName().startsWith(BASE_PACKAGE))
                .filter(found::add)
                .forEach(returned -> addProjections(returned, found));
    }

    private static Optional<String> refusalOf(Class<?> type) {
        return refusal(classesWithTests.get(type));
    }

    private static Optional<String> refusal(JavaClass type) {
        // An annotation can carry a stereotype for the classes that use it. It is not a bean itself.
        if (type.isAnnotation()) return Optional.empty();
        if (type.isAnnotatedWith(Entity.class) || type.isAnnotatedWith(MappedSuperclass.class))
            return Optional.of("an entity");
        if (type.isAnnotatedWith(Embeddable.class)) return Optional.of("a part of an entity");
        if (isRepository(type) || type.isAnnotatedWith(org.springframework.stereotype.Repository.class))
            return Optional.of("a repository");
        if (type.isMetaAnnotatedWith(Controller.class)) return Optional.of("a controller");
        if (type.isMetaAnnotatedWith(Component.class) || type.isMetaAnnotatedWith(ConfigurationProperties.class))
            return Optional.of("a Spring bean");
        if (STORED_AS_JSON.contains(type.getName())) return Optional.of("a stored JSON type");
        if (PROJECTIONS.contains(type.getName())) return Optional.of("a projection");
        boolean value = type.isInterface() || type.isEnum() || type.isRecord() || type.isAssignableTo(Throwable.class);
        return value ? Optional.empty() : Optional.of("a class");
    }
}

package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSlugReservation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import jakarta.persistence.Entity;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;

/** A generic response can expose an entity even when the controller returns a DTO by name. */
class HttpDtoArchitectureTest extends HephaestusArchitectureTest {

    @Test
    void shouldReturnNoEntityFromAController() {
        var handlers = StaffResponses.handlers(classes).toList();
        assertThat(handlers)
                .as("Check the REST handler discovery in StaffResponses")
                .isNotEmpty();
        assertThat(handlers.stream().flatMap(HttpDtoArchitectureTest::entities))
                .as(
                        "Return a DTO with the fields the client needs. See docs/contributor/coding-guidelines.mdx, Structure.")
                .isEmpty();
    }

    private static Stream<String> entities(Method handler) {
        return StaffResponses.reach(ResolvableType.forMethodReturnType(handler)).stream()
                .filter(type -> type.isAnnotationPresent(Entity.class))
                .map(type -> handler.toGenericString() + " reaches " + type.getName());
    }

    @Test
    void shouldUseNullableForAnOptionalDtoComponent() {
        assertThat(classes.stream()
                        .filter(type -> type.getSimpleName().endsWith("DTO"))
                        .map(JavaClass::reflect)
                        .flatMap(HttpDtoArchitectureTest::optionalComponents))
                .as(
                        "Use @Nullable T for an absent DTO component. See docs/contributor/coding-guidelines.mdx, Null safety.")
                .isEmpty();
    }

    private static Stream<String> optionalComponents(Class<?> dto) {
        var components = dto.getRecordComponents();
        if (components == null) return Stream.empty();
        return Arrays.stream(components)
                .filter(component -> component.getType() == Optional.class)
                .map(component -> dto.getName() + "." + component.getName());
    }

    private record LeakingDTO(List<WorkspaceSlugReservation> reservations) {}

    private record MisleadingDTO(Optional<String> slug) {}

    private record PublicDTO(@Nullable String slug) {}

    @WorkspaceScopedController
    abstract static class Fixture {
        @GetMapping("/fixture")
        abstract ResponseEntity<LeakingDTO> reservations();

        @GetMapping("/public")
        abstract ResponseEntity<List<PublicDTO>> available();
    }

    @Test
    void shouldFindAnEntityInsideAWrappedDtoOnAWorkspaceRoute() throws NoSuchMethodException {
        var handler = Fixture.class.getDeclaredMethod("reservations");
        var valid = Fixture.class.getDeclaredMethod("available");
        var fixture = classesWithTests.that(
                DescribedPredicate.describe("fixture controller", type -> type.isEquivalentTo(Fixture.class)));
        assertThat(StaffResponses.handlers(fixture)).containsExactlyInAnyOrder(handler, valid);
        assertThat(entities(valid)).isEmpty();
        assertThat(entities(handler)).singleElement().asString().contains(WorkspaceSlugReservation.class.getName());
    }

    @Test
    void shouldDistinguishAnOptionalWrapperFromANullableValue() {
        assertThat(optionalComponents(MisleadingDTO.class)).containsExactly(MisleadingDTO.class.getName() + ".slug");
        assertThat(optionalComponents(PublicDTO.class)).isEmpty();
    }
}

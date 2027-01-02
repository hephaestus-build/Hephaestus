package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationEntryDTO;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * No staff route returns the words of a person's conversation or what the person writes for themselves there (ADR 0202
 * rule 2). Staff are instance admins, workspace admins and workspace owners.
 *
 * <p>Private content is found from the routes that serve it, not listed by hand. Then the response of every staff handler
 * is walked, field by field, and must reach none of it.
 */
class StaffRoutesReturnNoPrivateContentTest extends HephaestusArchitectureTest {

    /** The routes that only their person reads, as their controllers map them. */
    private static final List<String> PRIVATE_PATHS = List.of(
            "/mentoring/conversations",
            "/mentoring/entries",
            "/mentoring/turns",
            "/notes",
            "/plans/programs",
            "/plans/goals",
            "/user/plans/goals",
            "/user/profile");

    /** One address that nobody serves any more would leave the types of its person unprotected without a word. */
    @Test
    void shouldFindARouteOfThePersonForEachPrivateAddress() {
        assertThat(PRIVATE_PATHS)
                .allSatisfy(address -> assertThat(ownRoutes(List.of(address)))
                        .as("routes of a person at %s", address)
                        .isNotEmpty());
    }

    @Test
    void shouldReturnNoPrivateContentFromAStaffRoute() {
        Set<Class<?>> privateTypes = privateTypes();
        assertThat(privateTypes)
                .as("the person's conversation must be private content, or the rule finds nothing")
                .contains(ConversationEntryDTO.class);

        Map<String, String> found = new TreeMap<>();
        StaffResponses.staffHandlers(classes).forEach(handler -> {
            String route = handler.getDeclaringClass().getSimpleName() + "." + handler.getName();
            reached(ResolvableType.forMethodReturnType(handler), privateTypes)
                    .ifPresent(type -> found.put(route, type.getSimpleName()));
        });

        assertThat(found)
                .as("staff routes that return a person's private content, with the private type each reaches")
                .isEmpty();
    }

    /** A staff route that tries to hand over a person's conversation, inside another shape. */
    @RestController
    @RequestMapping("/fixture")
    @RequireInstanceAdmin
    static class LeakingFixture {
        record SupportCaseDTO(String title, List<ConversationEntryDTO> messages) {}

        @GetMapping("/case")
        Optional<SupportCaseDTO> supportCase() {
            return Optional.empty();
        }
    }

    @Test
    void shouldFindAConversationInsideAStaffResponse() throws NoSuchMethodException {
        Method handler = LeakingFixture.class.getDeclaredMethod("supportCase");
        assertThat(StaffResponses.isStaff(handler)).isTrue();
        assertThat(reached(ResolvableType.forMethodReturnType(handler), privateTypes()))
                .contains(ConversationEntryDTO.class);
    }

    private static Set<Class<?>> privateTypes() {
        Set<Class<?>> types = new HashSet<>();
        ownRoutes(PRIVATE_PATHS).forEach(handler -> contentTypes(ResolvableType.forMethodReturnType(handler), types));
        return types;
    }

    /** The project types a person's route returns: generic pages and containers are unwrapped to what they hold. */
    private static void contentTypes(ResolvableType type, Set<Class<?>> into) {
        Class<?> raw = type.resolve();
        if (raw == null) return;
        if (raw.isArray()) {
            contentTypes(type.getComponentType(), into);
            return;
        }
        if (StaffResponses.isContainer(raw) || (StaffResponses.isProjectType(raw) && type.hasGenerics())) {
            Arrays.stream(type.getGenerics()).forEach(generic -> contentTypes(generic, into));
            if (StaffResponses.isContainer(raw)) return;
        }
        if (StaffResponses.isProjectType(raw) && !raw.isEnum() && raw.getTypeParameters().length == 0) into.add(raw);
    }

    /** The first private type that a response reaches through its fields, containers and subtypes. */
    private static Optional<Class<?>> reached(ResolvableType type, Set<Class<?>> privateTypes) {
        return StaffResponses.reach(type).stream()
                .filter(privateTypes::contains)
                .findFirst();
    }

    private static Stream<Method> ownRoutes(List<String> addresses) {
        return StaffResponses.handlers(classes)
                .filter(handler ->
                        addresses(handler).anyMatch(path -> addresses.stream().anyMatch(path::startsWith)))
                .filter(handler -> !StaffResponses.isStaff(handler));
    }

    /** The address of a handler is the one of its controller and then its own. */
    private static Stream<String> addresses(Method handler) {
        return paths(handler.getDeclaringClass())
                .flatMap(first -> paths(handler).map(first::concat));
    }

    private static Stream<String> paths(AnnotatedElement element) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(element, RequestMapping.class);
        return mapping == null || mapping.path().length == 0 ? Stream.of("") : Arrays.stream(mapping.path());
    }
}

package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.core.PrivateContent;
import de.tum.cit.aet.hephaestus.core.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackUsefulness;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * ADR 0125 and ADR 0164: no staff route returns a person's private content. Staff are instance admins, workspace admins
 * and workspace owners.
 *
 * <p>Private content is found from the routes that serve it, not listed by hand. Each type that a route of the person's
 * own conversation, Practice profile, personal goal or support shares returns is private, and so is each
 * {@link PrivateContent} type. Then the response of every staff handler is walked, field by field, and must reach none
 * of them. A new type on a person's route is private from its first route.
 *
 * <p>One staff route returns a person's words: the read of a support share, which the person addressed to that admin and
 * can revoke ({@link #SANCTIONED}).
 */
class StaffRoutesReturnNoPrivateContentTest extends HephaestusArchitectureTest {

    /** The routes that only their person reads, as their controllers map them. */
    private static final List<String> PRIVATE_PATHS = List.of(
            "/conversation",
            "/practice-profile",
            "/practices/standings",
            "/practice-groups/standings",
            "/practices/results",
            "/practices/feedback/practice-page",
            "/support-shares",
            "/user/personal-goal",
            "/user/support-shares");

    /** The staff handlers that return a person's content, each with the act of the person that allows it. */
    private static final Map<String, String> SANCTIONED = Map.of(
            "SupportShareAdminController.list",
            "lists the shares that people addressed to this admin; it shows no messages",
            "SupportShareAdminController.read",
            "reads one turn that its person shared with this admin, while the person lets it run");

    /**
     * Shapes that a person's route returns and that carry nothing of the person: the route makes them private by
     * reading only the person's own rows. Each says why a staff route may return the same shape.
     */
    private static final Map<Class<?>, String> SHARED_SHAPES = Map.of(
            ResultListDTO.class,
            "one result on one item, with no person; a scan report lists the results of its items (ADR 0125 decision 3,"
                    + " #4988)");

    @Test
    void shouldReturnNoPrivateContentFromAStaffRoute() {
        Set<Class<?>> privateTypes = privateTypes();
        assertThat(privateTypes)
                .as("the person's conversation must be private content, or the rule finds nothing")
                .contains(ConversationEntryDTO.class);

        Map<String, String> found = new TreeMap<>();
        Set<String> sanctionedAndFound = new TreeSet<>();
        StaffResponses.staffHandlers(classes).forEach(handler -> {
            String route = handler.getDeclaringClass().getSimpleName() + "." + handler.getName();
            reached(ResolvableType.forMethodReturnType(handler), privateTypes).ifPresent(type -> {
                if (SANCTIONED.containsKey(route)) sanctionedAndFound.add(route);
                else found.put(route, type.getSimpleName());
            });
        });

        assertThat(found)
                .as("staff routes that return a person's private content, with the private type each reaches")
                .isEmpty();
        assertThat(sanctionedAndFound)
                .as("sanctioned routes that no longer return private content: remove them from SANCTIONED")
                .containsExactlyInAnyOrderElementsOf(SANCTIONED.keySet());
    }

    /** A field that carries a developer's answer to feedback, by its type or by its name. */
    private static final Pattern ANSWER_FIELD = Pattern.compile("(?i).*disagree.*");

    /**
     * ADR 0164, amendment of 2026-12-05: a developer's answer to feedback is theirs, a disagreement's existence and time
     * included. No staff response reaches a resolution, a usefulness rating or a field named for a disagreement.
     */
    @Test
    void shouldReturnNoAnswerToFeedbackFromAStaffRoute() {
        Map<String, List<String>> found = new TreeMap<>();
        StaffResponses.staffHandlers(classes).forEach(handler -> {
            var fields = StaffResponses.reach(ResolvableType.forMethodReturnType(handler)).fields().stream()
                    .filter(StaffRoutesReturnNoPrivateContentTest::carriesAnAnswer)
                    .map(field -> field.getDeclaringClass().getSimpleName() + "." + field.getName())
                    .sorted()
                    .toList();
            if (!fields.isEmpty())
                found.put(handler.getDeclaringClass().getSimpleName() + "." + handler.getName(), fields);
        });
        // A workspace MCP tool acts for a workspace admin, so its outputs are staff reads too.
        classes.stream()
                .filter(type -> type.getPackageName().endsWith(".mcp"))
                .map(JavaClass::reflect)
                .filter(Class::isRecord)
                .forEach(type -> {
                    var fields = StaffResponses.reach(ResolvableType.forClass(type)).fields().stream()
                            .filter(StaffRoutesReturnNoPrivateContentTest::carriesAnAnswer)
                            .map(field -> field.getDeclaringClass().getSimpleName() + "." + field.getName())
                            .sorted()
                            .toList();
                    if (!fields.isEmpty()) found.put(type.getSimpleName(), fields);
                });
        assertThat(found)
                .as("staff routes and workspace tools whose output carries a developer's answer, with its fields")
                .isEmpty();
    }

    private static boolean carriesAnAnswer(Field field) {
        return field.getType() == FeedbackResolution.class
                || field.getType() == FeedbackUsefulness.class
                || ANSWER_FIELD.matcher(field.getName()).matches();
    }

    @Test
    void shouldFindAnAnswerInsideAStaffResponse() throws NoSuchMethodException {
        Method handler = LeakingFixture.class.getDeclaredMethod("answers");
        assertThat(StaffResponses.reach(ResolvableType.forMethodReturnType(handler))
                        .fields())
                .extracting(Field::getName)
                .contains("disagreedAt", "resolution");
    }

    /** The removed staff views of a person (ADR 0125 decision 2): none may come back under its old name. */
    private static final Pattern REMOVED_VIEW = Pattern.compile(
            ".*(ViewAsUser|UserViewRead|UserViewContext|UserViewSession|ViewedAccount|PerPersonResults|Impersonat).*");

    @Test
    void shouldHaveNoClassOfARemovedStaffView() {
        assertThat(classes.stream().map(JavaClass::getSimpleName).filter(REMOVED_VIEW.asMatchPredicate()))
                .as("classes named for View as user, Per-person results for admins or impersonation")
                .isEmpty();
    }

    /** A staff route that tries to hand over a person's conversation, inside another shape. */
    @RestController
    @RequestMapping("/fixture")
    @RequireInstanceAdmin
    static class LeakingFixture {
        record SupportCaseDTO(String title, List<ConversationEntryDTO> messages) {}

        record AnswerDTO(FeedbackResolution resolution) {}

        record ResultRowDTO(String summary, Instant disagreedAt, List<AnswerDTO> answers) {}

        @GetMapping("/answers")
        List<ResultRowDTO> answers() {
            return List.of();
        }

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
        classes.stream()
                .filter(type -> type.isAnnotatedWith(PrivateContent.class))
                .map(JavaClass::reflect)
                .forEach(types::add);
        StaffResponses.handlers(classes)
                .filter(StaffRoutesReturnNoPrivateContentTest::isPrivateRoute)
                .filter(handler -> !StaffResponses.isStaff(handler))
                .forEach(handler -> contentTypes(ResolvableType.forMethodReturnType(handler), types));
        assertThat(types)
                .as("shared shapes that no person's route returns any more: remove them from SHARED_SHAPES")
                .containsAll(SHARED_SHAPES.keySet());
        types.removeAll(SHARED_SHAPES.keySet());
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
        return StaffResponses.reach(type).types().stream()
                .filter(privateTypes::contains)
                .findFirst();
    }

    private static boolean isPrivateRoute(Method handler) {
        return Stream.concat(paths(handler.getDeclaringClass()), paths(handler))
                .anyMatch(path -> PRIVATE_PATHS.stream().anyMatch(path::startsWith));
    }

    private static Stream<String> paths(AnnotatedElement element) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(element, RequestMapping.class);
        return mapping == null ? Stream.empty() : Arrays.stream(mapping.path());
    }
}

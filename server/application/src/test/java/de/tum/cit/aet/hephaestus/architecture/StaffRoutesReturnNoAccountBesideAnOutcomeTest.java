package de.tum.cit.aet.hephaestus.architecture;

import static java.util.stream.Collectors.toCollection;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.core.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditActorRefDTO;
import de.tum.cit.aet.hephaestus.core.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.core.mcp.McpTool;
import de.tum.cit.aet.hephaestus.core.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewPersonDTO;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * ADR 0125 decision 4: no staff route returns an account ID beside an outcome. One response that names a person and
 * also holds what Hephaestus concluded about a practice is a view of that person.
 *
 * <p>A response names a person through a field of one of {@link #PERSON_TYPES}, or a field that holds a person's ID. It
 * holds an outcome when it reaches one of {@link #OUTCOME_TYPES} or a field named for one, which is how an MCP tool
 * carries it as text. The walk covers every staff handler, every handler that a workspace MCP tool stands for, and
 * every record that a tool package builds for its output.
 */
class StaffRoutesReturnNoAccountBesideAnOutcomeTest extends HephaestusArchitectureTest {

    private static final Set<Class<?>> PERSON_TYPES =
            Set.of(AccountRefDTO.class, ConfigAuditActorRefDTO.class, ReviewPersonDTO.class, UserInfoDTO.class);

    private static final Pattern PERSON_FIELD =
            Pattern.compile("(?i)\\w*accountids?|(developer|author|member|subject|user)(id|ids|login|logins)");

    private static final Set<Class<?>> OUTCOME_TYPES = Set.of(
            ResultOutcome.class,
            Severity.class,
            PracticeStanding.class,
            FeedbackResolution.class,
            FeedbackUsefulness.class);

    private static final Pattern OUTCOME_FIELD =
            Pattern.compile("(?i)\\w*(outcome|standing|usefulness|resolution)s?|severity|severities");

    /** A staff member's own act on the item: whoever it names is not the person the outcome is about. */
    private static final Set<String> MARKED_BY = Set.of("ResultMarkDTO.createdBy", "ResultMarkDTO.removedBy");

    /**
     * Open against decision 4: the detail of feedback on the work names its developer, as the work does (decision 12),
     * beside the results that the feedback rests on. The approval view of #5014 holds only the copy and its problems.
     * {@code actor} is the staff member who decided.
     */
    private static final Set<String> FEEDBACK_ON_WORK =
            Set.of("FeedbackDecisionDTO.actor", "ReviewFeedbackDetailDTO.person");

    /** The responses that hold both, each with every field through which it may name a person. */
    private static final Map<String, Set<String>> SANCTIONED = Map.of(
            "FeedbackReviewController.detail", FEEDBACK_ON_WORK,
            "FeedbackReviewController.recheck", FEEDBACK_ON_WORK,
            "FeedbackReviewController.retry", FEEDBACK_ON_WORK,
            "PracticeReviewOutputController.result", MARKED_BY);

    @Test
    void shouldReturnNoAccountBesideAnOutcomeFromAStaffRoute() {
        Map<String, ResolvableType> responses = new TreeMap<>();
        Stream.concat(StaffResponses.staffHandlers(classes), toolHandlers())
                .forEach(handler -> responses.put(
                        handler.getDeclaringClass().getSimpleName() + "." + handler.getName(),
                        ResolvableType.forMethodReturnType(handler)));

        assertThat(found(responses))
                .as("staff routes whose response names a person beside an outcome, with the fields that name one")
                .containsExactlyInAnyOrderEntriesOf(SANCTIONED);
    }

    @Test
    void shouldReturnNoAccountBesideAnOutcomeFromAWorkspaceTool() {
        Map<String, ResolvableType> outputs = new TreeMap<>();
        classes.stream()
                .filter(type -> type.getPackageName().endsWith(".mcp"))
                .map(JavaClass::reflect)
                .filter(Class::isRecord)
                .forEach(type -> outputs.put(type.getName(), ResolvableType.forClass(type)));

        assertThat(outputs.values())
                .as("a tool names members by account ID, so the walk must see that")
                .anyMatch(output -> !people(output).isEmpty());
        assertThat(found(outputs))
                .as("tool outputs that name a person beside an outcome")
                .isEmpty();
    }

    /** A staff route that tries to hand over each developer's outcome. */
    @RestController
    @RequestMapping("/fixture")
    @RequireInstanceAdmin
    static class LeakingFixture {
        record DeveloperDTO(AccountRefDTO account, List<ObservationDTO> observations) {}

        record ObservationDTO(ResultOutcome result) {}

        record TextRow(String developerAccountId, String outcome) {}

        record WorkRow(String repositoryId, ResultOutcome result) {}

        @GetMapping("/developers")
        List<DeveloperDTO> developers() {
            return List.of();
        }

        @GetMapping("/rows")
        List<TextRow> rows() {
            return List.of();
        }

        @GetMapping("/work")
        List<WorkRow> work() {
            return List.of();
        }
    }

    @Test
    void shouldFindOnlyTheResponsesThatNameAPersonBesideAnOutcome() {
        Map<String, ResolvableType> responses = new TreeMap<>();
        Arrays.stream(LeakingFixture.class.getDeclaredMethods())
                .filter(StaffResponses::isStaff)
                .forEach(handler -> responses.put(handler.getName(), ResolvableType.forMethodReturnType(handler)));

        assertThat(found(responses))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "developers", Set.of("DeveloperDTO.account"),
                        "rows", Set.of("TextRow.developerAccountId")));
    }

    private static Stream<Method> toolHandlers() {
        return classes.stream()
                .filter(type -> type.isAssignableTo(McpTool.class) && !type.isInterface())
                .map(type -> type.reflect().getAnnotation(McpToolFor.class))
                .flatMap(target -> Arrays.stream(target.controller().getDeclaredMethods())
                        .filter(method -> method.getName().equals(target.method())));
    }

    /** The responses that hold both, each with what names a person. */
    private static Map<String, Set<String>> found(Map<String, ResolvableType> responses) {
        Map<String, Set<String>> found = new TreeMap<>();
        responses.forEach((name, response) -> {
            Set<String> people = people(response);
            if (!people.isEmpty() && holdsOutcome(response)) found.put(name, people);
        });
        return found;
    }

    /** The fields through which a response names a person, or the person types it reaches through no field. */
    private static Set<String> people(ResolvableType response) {
        StaffResponses.Reach reach = StaffResponses.reach(response);
        Set<String> fields = reach.fields().stream()
                .filter(field -> !PERSON_TYPES.contains(field.getDeclaringClass()))
                .filter(field -> PERSON_FIELD.matcher(field.getName()).matches() || holdsPersonType(field))
                .map(field -> field.getDeclaringClass().getSimpleName() + "." + field.getName())
                .collect(toCollection(TreeSet::new));
        if (!fields.isEmpty()) return fields;
        return reach.types().stream()
                .filter(PERSON_TYPES::contains)
                .map(Class::getSimpleName)
                .collect(toCollection(TreeSet::new));
    }

    private static boolean holdsPersonType(Field field) {
        ResolvableType type = ResolvableType.forField(field);
        return Stream.concat(Stream.of(type), Arrays.stream(type.getGenerics()))
                .anyMatch(held -> PERSON_TYPES.stream().anyMatch(person -> person == held.resolve()));
    }

    private static boolean holdsOutcome(ResolvableType response) {
        StaffResponses.Reach reach = StaffResponses.reach(response);
        return reach.types().stream().anyMatch(OUTCOME_TYPES::contains)
                || reach.fields().stream()
                        .anyMatch(
                                field -> OUTCOME_FIELD.matcher(field.getName()).matches());
    }
}

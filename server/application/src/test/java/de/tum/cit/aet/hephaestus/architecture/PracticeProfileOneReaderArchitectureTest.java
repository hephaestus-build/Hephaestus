package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * ADR 0047 and ADR 0202 rule 3: the Practice profile has one reader. Each of its reads serves the signed-in developer and
 * never takes a person to read on behalf of. A handler parameter, a
 * bound filter field or a path variable that names a person would let a caller ask for someone else's profile.
 */
class PracticeProfileOneReaderArchitectureTest extends HephaestusArchitectureTest {

    /** Reads of the practice profile and of the questions and findings about the reader. */
    private static final List<String> PROFILE_PATHS = List.of(
            "/reviews",
            "/my-reviews",
            "/evaluation/traces/mine",
            "/evaluation/traces/items/{itemId}/mine",
            "/practice-profile",
            "/practices/standings",
            "/practice-groups/standings",
            "/practices/checks",
            "/practices/feedback/practice-page");

    private static final Pattern NAMES_A_PERSON = Pattern.compile(
            "(?i)(user|login|developer|account|person|member|author|subject|recipient)(id|ids|login|logins|name)?");

    @Test
    void noPracticeProfileReadTakesAPersonToReadOnBehalfOf() {
        var controllers = profileControllers().toList();
        assertThat(controllers)
                .extracting(JavaClass::getSimpleName)
                .contains(
                        "ReviewQuestionsController",
                        "MyReviewsController",
                        "ItemTraceController",
                        "RunHistoryController",
                        "PracticePageFeedbackController");

        List<String> violations = controllers.stream()
                .flatMap(controller -> Arrays.stream(controller.reflect().getDeclaredMethods()))
                .filter(method -> AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class))
                .flatMap(PracticeProfileOneReaderArchitectureTest::personInputs)
                .sorted()
                .toList();
        assertThat(violations).isEmpty();
    }

    @Test
    void onlyTheAuthorsReadersUseDeliveredFeedback() {
        var callers = classes.stream()
                .flatMap(type -> type.getMethodCallsFromSelf().stream())
                .filter(call -> call.getTargetOwner().getSimpleName().equals("DeliveredFeedback")
                        && call.getTarget().getName().equals("read"))
                .map(JavaMethodCall::getOriginOwner)
                .map(JavaClass::getSimpleName)
                .distinct()
                .toList();
        assertThat(callers)
                .containsExactlyInAnyOrder(
                        "RecurringCards", "FeedbackResponseService", "CheckFeedbackQuery", "FeedbackCardController");
    }

    private static Stream<JavaClass> profileControllers() {
        return classes.stream().filter(type -> {
            var controller = type.reflect();
            if (paths(controller).anyMatch(PracticeProfileOneReaderArchitectureTest::profilePath)) return true;
            if (paths(controller).anyMatch("/evaluation/traces"::equals))
                return Arrays.stream(controller.getDeclaredMethods())
                        .flatMap(PracticeProfileOneReaderArchitectureTest::paths)
                        .map(path -> "/evaluation/traces" + path)
                        .anyMatch(PracticeProfileOneReaderArchitectureTest::profilePath);
            // A controller can put the complete path on the handler, including when it also serves staff routes.
            return AnnotatedElementUtils.hasAnnotation(controller, RestController.class)
                    && Arrays.stream(controller.getDeclaredMethods())
                            .flatMap(PracticeProfileOneReaderArchitectureTest::paths)
                            .anyMatch(PracticeProfileOneReaderArchitectureTest::profilePath);
        });
    }

    private static boolean profilePath(String path) {
        return PROFILE_PATHS.stream().anyMatch(path::startsWith);
    }

    private static Stream<String> personInputs(Method handler) {
        String where = handler.getDeclaringClass().getSimpleName() + "." + handler.getName();
        var fromPaths = paths(handler)
                .flatMap(path -> Pattern.compile("\\{([^}:]+)").matcher(path).results())
                .map(match -> match.group(1))
                .filter(PracticeProfileOneReaderArchitectureTest::namesAPerson)
                .map(variable -> where + " has the path variable {" + variable + "}");
        var fromParameters =
                Arrays.stream(handler.getParameters()).flatMap(parameter -> personInputs(where, parameter));
        return Stream.concat(fromPaths, fromParameters);
    }

    private static Stream<String> personInputs(String where, Parameter parameter) {
        assertThat(parameter.isNamePresent())
                .as("%s is compiled without parameter names, so this rule cannot read them", where)
                .isTrue();
        var names = Stream.of(
                        parameter.getName(),
                        boundName(parameter.getAnnotation(PathVariable.class)),
                        boundName(parameter.getAnnotation(RequestParam.class)))
                .filter(name -> !name.isEmpty());
        var direct = names.filter(PracticeProfileOneReaderArchitectureTest::namesAPerson)
                .map(name -> where + " takes the parameter " + name);
        // A record bound from the query string, such as a filter object, exposes each component as a parameter.
        var bound = parameter.getType().isRecord()
                ? Arrays.stream(parameter.getType().getRecordComponents())
                        .map(RecordComponent::getName)
                        .filter(PracticeProfileOneReaderArchitectureTest::namesAPerson)
                        .map(name -> where + " binds " + parameter.getType().getSimpleName() + "." + name)
                : Stream.<String>empty();
        return Stream.concat(direct, bound);
    }

    private static String boundName(@Nullable PathVariable annotation) {
        return annotation == null ? "" : annotation.name().isEmpty() ? annotation.value() : annotation.name();
    }

    private static String boundName(@Nullable RequestParam annotation) {
        return annotation == null ? "" : annotation.name().isEmpty() ? annotation.value() : annotation.name();
    }

    private static boolean namesAPerson(String name) {
        return NAMES_A_PERSON.matcher(name).matches();
    }

    private static Stream<String> paths(AnnotatedElement element) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(element, RequestMapping.class);
        return mapping == null ? Stream.empty() : Arrays.stream(mapping.path());
    }
}

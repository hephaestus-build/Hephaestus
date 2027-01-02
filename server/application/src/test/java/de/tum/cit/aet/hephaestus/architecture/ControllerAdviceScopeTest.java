package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.ReviewScheduleController;
import de.tum.cit.aet.hephaestus.testconfig.ApplicationClasses;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.OrderUtils;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerTypePredicate;

/**
 * An advice that selects its controllers by package loses them without a compile error when a package moves, and the
 * global advice then answers {@code 500}. The list in {@code controller-advices.txt} names no package, so a move must
 * leave it as it is. It also has each advice without a scope, and the {@code @Order} value of every advice.
 */
@Tag("architecture")
class ControllerAdviceScopeTest {

    private static final String SCHEDULE = " <- ReviewScheduleControllerAdvice " + Ordered.HIGHEST_PRECEDENCE;

    @Test
    void shouldAnswerEveryControllerWithTheListedAdvices() {
        var controllers = ApplicationClasses.annotatedWith(RestController.class);

        assertThat(controllers).extracting(Class::getSimpleName).doesNotHaveDuplicates();
        assertThat(scopes(controllers, ControllerAdviceScopeTest::selection))
                .as("the advices that answer every controller, and the advices with a scope for each controller")
                .containsExactlyElementsOf(listed());
    }

    @Test
    void shouldNameAControllerThatItsAdviceNoLongerSelects() {
        var controllers = ApplicationClasses.annotatedWith(RestController.class);

        var narrowed = scopes(
                controllers,
                advice -> advice.getSimpleName().equals("ReviewScheduleControllerAdvice")
                        ? HandlerTypePredicate.forAssignableType(ReviewScheduleController.class)
                        : selection(advice));

        assertThat(listed()).contains("ReviewBatchController" + SCHEDULE);
        assertThat(narrowed)
                .contains("ReviewScheduleController" + SCHEDULE)
                .doesNotContain("ReviewBatchController" + SCHEDULE);
    }

    /** One line for the advices without a scope, then one for each controller that an advice with a scope answers. */
    private static List<String> scopes(List<Class<?>> controllers, Function<Class<?>, HandlerTypePredicate> selection) {
        var advices = ApplicationClasses.annotatedWith(ControllerAdvice.class);
        var unscoped = advices.stream()
                .filter(ControllerAdviceScopeTest::selectsEveryController)
                .toList();
        var lines = new ArrayList<String>();
        lines.add(line("every controller", unscoped));
        controllers.stream().sorted(Comparator.comparing(Class::getSimpleName)).forEach(controller -> {
            var answering = advices.stream()
                    .filter(advice -> !unscoped.contains(advice)
                            && selection.apply(advice).test(controller))
                    .toList();
            if (!answering.isEmpty()) lines.add(line(controller.getSimpleName(), answering));
        });
        return lines;
    }

    private static String line(String controller, List<Class<?>> advices) {
        return advices.stream()
                .sorted(Comparator.<Class<?>>comparingInt(ControllerAdviceScopeTest::order)
                        .thenComparing(Class::getSimpleName))
                .map(advice -> advice.getSimpleName() + " " + order(advice))
                .collect(Collectors.joining(", ", controller + " <- ", ""));
    }

    /** An advice without an order comes last, as in Spring. */
    private static int order(Class<?> advice) {
        return OrderUtils.getOrder(advice, Ordered.LOWEST_PRECEDENCE);
    }

    private static boolean selectsEveryController(Class<?> adviceType) {
        var advice = advice(adviceType);
        return advice.basePackages().length == 0
                && advice.basePackageClasses().length == 0
                && advice.assignableTypes().length == 0
                && advice.annotations().length == 0;
    }

    /** The same selection that {@code ControllerAdviceBean} builds from the advice's attributes. */
    private static HandlerTypePredicate selection(Class<?> adviceType) {
        var advice = advice(adviceType);
        return HandlerTypePredicate.builder()
                .basePackage(advice.basePackages())
                .basePackageClass(advice.basePackageClasses())
                .assignableType(advice.assignableTypes())
                .annotation(advice.annotations())
                .build();
    }

    private static ControllerAdvice advice(Class<?> adviceType) {
        return Objects.requireNonNull(AnnotatedElementUtils.findMergedAnnotation(adviceType, ControllerAdvice.class));
    }

    private static List<String> listed() {
        try (var list = Objects.requireNonNull(
                ControllerAdviceScopeTest.class.getResourceAsStream("/architecture/controller-advices.txt"))) {
            return new String(list.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

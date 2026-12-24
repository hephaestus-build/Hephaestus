package de.tum.cit.aet.hephaestus.platform.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.platform.errors.ThrownTypeFirstExceptionResolver.Handlers;
import de.tum.cit.aet.hephaestus.testconfig.ApplicationClasses;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedWebMvcConfiguration;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils.MethodFilter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.ControllerAdviceBean;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

/**
 * Every advice and every controller of the application, as the application finds them: which handler answers depends
 * on what was thrown, never on what caused it or on the package that holds an advice.
 */
class ThrownTypeFirstExceptionResolverTest extends BaseUnitTest {

    private static final MethodFilter HANDLERS =
            method -> AnnotatedElementUtils.hasAnnotation(method, ExceptionHandler.class);

    private static Advices discovered;
    private static Advices reversed;
    /** One controller for each set of advices that applies to some controller, and each with handlers of its own. */
    private static Collection<Class<?>> controllers;

    /** The application's advices, as a context that found them in this order asks them. */
    private record Advices(ThrownTypeFirstExceptionResolver resolver, List<ControllerAdviceBean> beans) {
        static Advices foundAs(List<Class<?>> types) {
            var context = new GenericApplicationContext();
            for (var type : types) register(context, type);
            context.refresh();
            var resolver =
                    new WorkspaceScopedWebMvcConfiguration(Optional.empty()).getExceptionHandlerExceptionResolver();
            resolver.setApplicationContext(context);
            resolver.afterPropertiesSet();
            return new Advices(resolver, ControllerAdviceBean.findAnnotatedBeans(context));
        }

        private static <T> void register(GenericApplicationContext context, Class<T> type) {
            context.registerBean(type, () -> mock(type));
        }

        List<ControllerAdviceBean> of(Class<?> controller) {
            return beans.stream()
                    .filter(advice -> advice.isApplicableToBeanType(controller))
                    .filter(advice -> !named(type(advice)).isEmpty())
                    .toList();
        }

        @Nullable
        Method answer(Object controller, Exception thrown) {
            var answer = resolver.getExceptionHandlerMethod(
                    new HandlerMethod(controller, ClassUtils.getMethod(Object.class, "toString")),
                    thrown,
                    new ServletWebRequest(new MockHttpServletRequest()));
            return answer == null ? null : answer.getMethod();
        }
    }

    @BeforeAll
    static void discover() {
        var advices = ApplicationClasses.annotatedWith(ControllerAdvice.class);
        discovered = Advices.foundAs(advices);
        reversed = Advices.foundAs(advices.reversed());
        var distinct = new LinkedHashMap<Object, Class<?>>();
        for (var controller : ApplicationClasses.annotatedWith(RestController.class))
            distinct.putIfAbsent(
                    named(controller).isEmpty()
                            ? discovered.of(controller).stream()
                                    .map(ThrownTypeFirstExceptionResolverTest::type)
                                    .toList()
                            : controller,
                    controller);
        controllers = distinct.values();
    }

    private static Class<?> type(ControllerAdviceBean advice) {
        return Objects.requireNonNull(advice.getBeanType());
    }

    /** The exceptions that a handler of the type names. {@link Exception} itself names none. */
    private static Set<Class<?>> named(Class<?> type) {
        return MethodIntrospector.selectMethods(type, HANDLERS).stream()
                .flatMap(method -> named(method).stream())
                .filter(exception -> exception != Exception.class)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static List<Class<?>> named(Method handler) {
        var annotation =
                Objects.requireNonNull(AnnotatedElementUtils.findMergedAnnotation(handler, ExceptionHandler.class));
        var types = annotation.value().length > 0 ? annotation.value() : handler.getParameterTypes();
        return Arrays.stream(types).filter(Throwable.class::isAssignableFrom).toList();
    }

    /** Exceptions of every named type, each with the cause that a case sets: most have no constructor that takes one. */
    private static final class Failures {
        private final Map<Class<?>, Exception> thrown = new HashMap<>();
        private final Map<Class<?>, Exception> causes = new HashMap<>();

        Exception of(Class<?> type) {
            return thrown.computeIfAbsent(type, named -> (Exception) mock(
                    named,
                    withSettings()
                            .stubOnly()
                            .defaultAnswer(
                                    call -> "getCause".equals(call.getMethod().getName()) ? causes.get(named) : null)));
        }

        Exception of(Class<?> type, Class<?> cause) {
            causes.clear();
            causes.put(type, of(cause));
            return of(type);
        }

        Exception alone(Class<?> type) {
            causes.clear();
            return of(type);
        }
    }

    /** Calls the case for each controller with every exception that a handler names for it. */
    private static void forEachController(BiConsumer<Object, Set<Class<?>>> check) {
        assertThat(controllers).hasSizeGreaterThan(5);
        for (var controller : controllers) {
            var exceptions = named(controller);
            discovered.of(controller).forEach(advice -> exceptions.addAll(named(type(advice))));
            check.accept(mock(controller), exceptions);
        }
    }

    @Test
    void shouldAnswerTheThrownExceptionWhateverItsCause() {
        var failures = new Failures();
        forEachController((controller, exceptions) -> {
            for (var thrown : exceptions) {
                var answer = discovered.answer(controller, failures.alone(thrown));
                assertThat(answer).isNotNull();
                assertThat(named(answer)).anyMatch(named -> named != Exception.class && named.isAssignableFrom(thrown));
                for (var cause : exceptions)
                    if (cause != thrown)
                        assertThat(discovered.answer(controller, failures.of(thrown, cause)))
                                .as("%s caused by %s", thrown.getSimpleName(), cause.getSimpleName())
                                .isEqualTo(answer);
            }
        });
    }

    @Test
    void shouldAskTheControllerBeforeAnAdviceThatNamesTheSameException() {
        var failures = new Failures();
        var shared = new ArrayList<Class<?>>();
        for (var controller : controllers)
            for (var thrown : named(controller)) {
                if (discovered.of(controller).stream()
                        .flatMap(advice -> named(type(advice)).stream())
                        .anyMatch(named -> named.isAssignableFrom(thrown))) shared.add(thrown);
                assertThat(Objects.requireNonNull(discovered.answer(mock(controller), failures.alone(thrown)))
                                .getDeclaringClass())
                        .isEqualTo(controller);
            }
        assertThat(shared).isNotEmpty();
    }

    @Test
    void shouldAnswerTheSameWhenTheAdvicesAreFoundInAnotherOrder() {
        var failures = new Failures();
        forEachController((controller, exceptions) -> {
            for (var outer : exceptions) {
                // One wrapper for all causes of the failure: a new one reads the whole stack each time.
                var unnamed = new Exception("No handler names this wrapper", failures.of(outer));
                for (var inner : exceptions) {
                    var failure = outer == inner ? failures.alone(outer) : failures.of(outer, inner);
                    assertThat(reversed.answer(controller, failure)).isEqualTo(discovered.answer(controller, failure));
                    assertThat(reversed.answer(controller, unnamed)).isEqualTo(discovered.answer(controller, unnamed));
                }
            }
        });
    }

    static final class NamesIllegalState {
        @ExceptionHandler(IllegalStateException.class)
        void answer() {}
    }

    static final class AnswersEverything {
        @ExceptionHandler(Exception.class)
        void answer() {}
    }

    private static List<Handlers> handlersOf(Object... beans) {
        return Arrays.stream(beans)
                .map(bean -> new Handlers(() -> bean, new ExceptionHandlerMethodResolver(bean.getClass())))
                .toList();
    }

    @Test
    void shouldAnswerAnExceptionWhoseCauseLeadsBackToIt() {
        var named = new NamesIllegalState();
        var everything = new AnswersEverything();
        var outer = new IllegalStateException("outer");
        outer.initCause(new Exception("inner", outer));
        var unnamed = new Exception("outer");
        unnamed.initCause(new Exception("inner", unnamed));

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertThat(ThrownTypeFirstExceptionResolver.answer(handlersOf(everything, named), outer))
                    .hasValueSatisfying(answer -> {
                        assertThat(answer.bean()).isSameAs(named);
                        assertThat(answer.named()).isSameAs(outer);
                    });
            assertThat(ThrownTypeFirstExceptionResolver.answer(handlersOf(named, everything), unnamed))
                    .hasValueSatisfying(answer -> assertThat(answer.bean()).isSameAs(everything));
            assertThat(ThrownTypeFirstExceptionResolver.answer(handlersOf(named), unnamed))
                    .isEmpty();
        });
    }

    /** Two such advices would answer in the order of their package names, so a move would change the answer. */
    @Test
    void shouldNotGiveOneExceptionToTwoAdvicesOfEqualOrder() {
        var overlaps = new ArrayList<String>();
        for (var controller : controllers) {
            var advices = discovered.of(controller);
            for (var first : advices)
                for (var second : advices.subList(advices.indexOf(first) + 1, advices.size()))
                    if (first.getOrder() == second.getOrder())
                        for (var one : named(type(first)))
                            for (var other : named(type(second)))
                                if (one.isAssignableFrom(other) || other.isAssignableFrom(one))
                                    overlaps.add("%s: %s (%s) and %s (%s)"
                                            .formatted(
                                                    controller.getSimpleName(),
                                                    type(first).getSimpleName(),
                                                    one.getSimpleName(),
                                                    type(second).getSimpleName(),
                                                    other.getSimpleName()));
        }
        assertThat(overlaps).isEmpty();
    }
}

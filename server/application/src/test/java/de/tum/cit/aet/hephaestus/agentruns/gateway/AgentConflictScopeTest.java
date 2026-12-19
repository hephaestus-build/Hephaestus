package de.tum.cit.aet.hephaestus.agentruns.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.aimodels.agent.config.ModelControllerAdvice;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.PersonalAiController;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.LlmProxyController;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.ConversationConcurrentWriteAdvice;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.ConversationControllerAdvice;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.web.ConversationController;
import de.tum.cit.aet.hephaestus.reviews.agent.adapter.ReviewControllerAdvice;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.testconfig.ApplicationClasses;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

/**
 * One owner's advice answers each conflict on each route. Without it, {@code GlobalControllerAdvice} answers a version
 * conflict without the type that the client reads, and a job-state conflict with {@code 500}.
 */
class AgentConflictScopeTest extends BaseUnitTest {
    private static final List<OwnerAdvice> ADVICES = Stream.of(
                    AgentConcurrentWriteAdvice.class,
                    ConversationConcurrentWriteAdvice.class,
                    ConversationControllerAdvice.class,
                    ModelControllerAdvice.class,
                    ReviewControllerAdvice.class)
            .map(OwnerAdvice::of)
            .toList();

    @Test
    void shouldAnswerAVersionConflictOnceOnEveryAgentRoute() {
        var controllers = ApplicationClasses.annotatedWith(RestController.class).stream()
                .filter(controller -> controller.getPackageName().contains(".agent"))
                .toList();

        assertThat(controllers)
                .as("the scan finds the routes of every owner")
                .contains(
                        AgentRunController.class,
                        LlmProxyController.class,
                        ConversationController.class,
                        PersonalAiController.class);
        assertThat(controllers)
                .allSatisfy(controller -> assertThat(answering(controller, OptimisticLockingFailureException.class))
                        .as(controller.getSimpleName())
                        .hasSize(1));
    }

    @Test
    void shouldAnswerAJobStateConflictOnEveryMarkedSandboxRoute() {
        assertThat(ApplicationClasses.annotatedWith(SandboxRoute.class))
                .contains(AgentRunController.class, LlmProxyController.class)
                .allSatisfy(controller -> assertThat(answering(controller, ReviewJobStateConflictException.class))
                        .as(controller.getSimpleName())
                        .containsExactly(ReviewControllerAdvice.class));
    }

    private static List<Class<?>> answering(Class<?> controller, Class<? extends Throwable> thrown) {
        return ADVICES.stream()
                .filter(advice -> advice.routes().test(controller)
                        && advice.handlers().resolveMethodByExceptionType(thrown) != null)
                .<Class<?>>map(OwnerAdvice::type)
                .toList();
    }

    private record OwnerAdvice(Class<?> type, HandlerTypePredicate routes, ExceptionHandlerMethodResolver handlers) {

        /** The same selection that {@code ControllerAdviceBean} builds from the advice's attributes. */
        static OwnerAdvice of(Class<?> type) {
            var advice =
                    Objects.requireNonNull(AnnotatedElementUtils.findMergedAnnotation(type, ControllerAdvice.class));
            var routes = HandlerTypePredicate.builder()
                    .basePackage(advice.basePackages())
                    .basePackageClass(advice.basePackageClasses())
                    .assignableType(advice.assignableTypes())
                    .annotation(advice.annotations())
                    .build();
            return new OwnerAdvice(type, routes, new ExceptionHandlerMethodResolver(type));
        }
    }
}

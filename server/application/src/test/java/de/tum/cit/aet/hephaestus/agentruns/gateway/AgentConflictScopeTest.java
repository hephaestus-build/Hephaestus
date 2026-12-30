package de.tum.cit.aet.hephaestus.agentruns.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.Application;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelControllerAdvice;
import de.tum.cit.aet.hephaestus.aimodels.config.PersonalAiController;
import de.tum.cit.aet.hephaestus.aimodels.proxy.LlmProxyController;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationConcurrentWriteAdvice;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationControllerAdvice;
import de.tum.cit.aet.hephaestus.mentor.conversation.web.MentorMessagesController;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewControllerAdvice;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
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

    private static final String BASE_PACKAGE = Application.class.getPackageName();

    /** The packages with the routes that a sandbox calls, or that show and steer an agent's work. */
    private static final List<String> AGENT_PACKAGES = List.of(
            "agentruns",
            "aimodels",
            "mentor.conversation.host",
            "mentor.conversation.web",
            "mentor.gateway",
            "mentor.proxy",
            "reviews.job");

    @Test
    void shouldAnswerAVersionConflictOnceOnEveryAgentRoute() {
        var controllers = ApplicationClasses.annotatedWith(RestController.class).stream()
                .filter(AgentConflictScopeTest::isAgentRoute)
                .toList();

        assertThat(controllers)
                .as("the scan finds the routes of every owner")
                .contains(
                        AgentRunController.class,
                        LlmProxyController.class,
                        MentorMessagesController.class,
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

    private static boolean isAgentRoute(Class<?> controller) {
        String name = controller.getPackageName() + ".";
        return AGENT_PACKAGES.stream().anyMatch(owner -> name.startsWith(BASE_PACKAGE + "." + owner + "."));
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

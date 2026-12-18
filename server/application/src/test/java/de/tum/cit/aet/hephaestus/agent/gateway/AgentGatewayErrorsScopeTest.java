package de.tum.cit.aet.hephaestus.agent.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agent.conversation.host.ConversationTurnController;
import de.tum.cit.aet.hephaestus.agent.conversation.host.TurnContextController;
import de.tum.cit.aet.hephaestus.agent.job.ReviewSandboxController;
import de.tum.cit.aet.hephaestus.agent.proxy.LlmProxyController;
import de.tum.cit.aet.hephaestus.agent.proxy.ResultAdmissionController;
import de.tum.cit.aet.hephaestus.core.evaluation.EvaluationController;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerTypePredicate;

/**
 * The gateway advice answers every route a sandbox calls and no other route. It selects them without naming a
 * controller of another owner, so the owners of the review runtime, result admission and the model proxy mark their
 * own controllers with {@link SandboxRoute}.
 */
class AgentGatewayErrorsScopeTest extends BaseUnitTest {

    private static final String ROOT = "de.tum.cit.aet.hephaestus";

    /** The same selection that {@code ControllerAdviceBean} builds from the advice's attributes. */
    private static HandlerTypePredicate selection() {
        var advice = Objects.requireNonNull(
                AnnotatedElementUtils.findMergedAnnotation(AgentGatewayErrors.class, ControllerAdvice.class));
        return HandlerTypePredicate.builder()
                .basePackage(advice.basePackages())
                .basePackageClass(advice.basePackageClasses())
                .assignableType(advice.assignableTypes())
                .annotation(advice.annotations())
                .build();
    }

    /** Every REST controller of the application, whatever runtime role or profile would register it. */
    private static List<Class<?>> controllers() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader reader) {
                return reader.getAnnotationMetadata().hasAnnotation(RestController.class.getName());
            }
        };
        return scanner.findCandidateComponents(ROOT).stream()
                .map(BeanDefinition::getBeanClassName)
                .filter(Objects::nonNull)
                .<Class<?>>map(
                        name -> ClassUtils.resolveClassName(name, AgentGatewayErrorsScopeTest.class.getClassLoader()))
                .toList();
    }

    /** A sandbox calls the routes under these prefixes, and no client of a person does. */
    private static boolean sandboxRoute(Class<?> controller) {
        var mapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        return mapping != null
                && Arrays.stream(mapping.path())
                        .anyMatch(path -> path.startsWith("/internal/agent") || path.startsWith("/internal/llm"));
    }

    @Test
    void shouldAnswerEverySandboxRouteAndNoOtherRoute() {
        var selection = selection();
        var controllers = controllers();

        assertThat(controllers)
                .as("the scan finds the sandbox routes of every owner")
                .contains(
                        AgentRunController.class,
                        AgentNextController.class,
                        CompositionController.class,
                        ConversationTurnController.class,
                        TurnContextController.class,
                        ReviewSandboxController.class,
                        ResultAdmissionController.class,
                        LlmProxyController.class,
                        EvaluationController.class);
        assertThat(controllers)
                .filteredOn(AgentGatewayErrorsScopeTest::sandboxRoute)
                .allSatisfy(controller -> assertThat(selection.test(controller))
                        .as("%s is a sandbox route", controller.getName())
                        .isTrue());
        assertThat(controllers)
                .filteredOn(controller -> !sandboxRoute(controller))
                .allSatisfy(controller -> assertThat(selection.test(controller))
                        .as("%s is no sandbox route", controller.getName())
                        .isFalse());
    }
}

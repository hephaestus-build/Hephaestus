package de.tum.cit.aet.hephaestus.agent.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agent.config.ModelControllerAdvice;
import de.tum.cit.aet.hephaestus.agent.config.PersonalAiController;
import de.tum.cit.aet.hephaestus.agent.conversation.ConversationControllerAdvice;
import de.tum.cit.aet.hephaestus.agent.conversation.web.ConversationController;
import de.tum.cit.aet.hephaestus.agent.proxy.LlmProxyController;
import de.tum.cit.aet.hephaestus.testconfig.ApplicationClasses;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerTypePredicate;

/**
 * Each owner's advice answers a version conflict on its own routes, so a controller that no advice selects would answer
 * {@code 500}.
 */
class AgentConflictScopeTest extends BaseUnitTest {
    private static final List<HandlerTypePredicate> SELECTIONS = Stream.of(
                    AgentConcurrentWriteAdvice.class, ConversationControllerAdvice.class, ModelControllerAdvice.class)
            .map(AgentConflictScopeTest::selection)
            .toList();

    /** The same selection that {@code ControllerAdviceBean} builds from the advice's attributes. */
    private static HandlerTypePredicate selection(Class<?> type) {
        var advice = Objects.requireNonNull(AnnotatedElementUtils.findMergedAnnotation(type, ControllerAdvice.class));
        return HandlerTypePredicate.builder()
                .basePackage(advice.basePackages())
                .basePackageClass(advice.basePackageClasses())
                .assignableType(advice.assignableTypes())
                .annotation(advice.annotations())
                .build();
    }

    @Test
    void shouldAnswerAVersionConflictOnEveryAgentRoute() {
        var controllers = ApplicationClasses.annotatedWith(RestController.class).stream()
                .filter(controller -> controller.getPackageName().startsWith("de.tum.cit.aet.hephaestus.agent"))
                .toList();

        assertThat(controllers)
                .as("the scan finds the routes of every owner")
                .contains(
                        AgentRunController.class,
                        LlmProxyController.class,
                        ConversationController.class,
                        PersonalAiController.class);
        assertThat(controllers)
                .allMatch(controller -> SELECTIONS.stream().anyMatch(selection -> selection.test(controller)));
    }
}

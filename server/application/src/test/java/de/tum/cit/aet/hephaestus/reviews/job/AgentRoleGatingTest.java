package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunReaper;
import de.tum.cit.aet.hephaestus.delivery.silentmode.SilentModeService;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanDriver;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.mock.env.MockEnvironment;

class AgentRoleGatingTest extends BaseUnitTest {

    private static final String AGENT_ON = RuntimeRole.AGENT_ENABLED_PROPERTY + "=true";

    @Test
    void shouldPollJobsOnlyWithTheAgentRuntime() {
        assertThat(registers(ReviewSandboxRuns.class)).isFalse();
        assertThat(registers(ReviewSandboxRuns.class, AGENT_ON)).isTrue();
        assertThat(registers(ReviewSandboxRuns.class, AGENT_ON, RuntimeRole.SERVER_PROPERTY + "=false"))
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(classes = {ReviewJobEventListener.class, ScanDriver.class})
    void shouldSubmitJobsOnlyWhenAgentJobsAreOn(Class<?> submitter) {
        assertThat(registers(submitter)).isFalse();
        assertThat(registers(submitter, AGENT_ON)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(classes = {AgentRunReaper.class, ReviewJobCompletionService.class})
    void shouldMaintainJobsWheneverTheServerRoleIsOn(Class<?> maintenance) {
        assertThat(registers(maintenance)).isTrue();
        assertThat(registers(maintenance, AGENT_ON)).isTrue();
        assertThat(registers(maintenance, AGENT_ON, RuntimeRole.SERVER_PROPERTY + "=false"))
                .isFalse();
    }

    @Test
    void shouldLoadSettingsAndSilentModeOnEveryRole() {
        assertThat(InstanceSettingsService.class.isAnnotationPresent(ConditionalOnServerRole.class))
                .isFalse();
        assertThat(SilentModeService.class.isAnnotationPresent(ConditionalOnServerRole.class))
                .isFalse();
    }

    /** Evaluates the type's conditions as component scanning does, without instantiating it. */
    private static boolean registers(Class<?> type, String... properties) {
        MockEnvironment environment = new MockEnvironment();
        TestPropertyValues.of(properties).applyTo(environment);
        DefaultListableBeanFactory registry = new DefaultListableBeanFactory();
        new AnnotatedBeanDefinitionReader(registry, environment).registerBean(type);
        return registry.getBeanNamesForType(type).length > 0;
    }
}

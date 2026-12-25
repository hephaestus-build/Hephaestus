package de.tum.cit.aet.hephaestus;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatcher;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.kubernetes.KubernetesSandboxProperties;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import io.fabric8.kubernetes.client.KubernetesClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

class HephaestusApplicationIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ApplicationContext application;

    @Test
    void shouldLoadApplicationContextWhenUsingBaseIntegrationTest() {}

    /** Without agents, the server needs neither a cluster nor the metadata of its pod. */
    @Test
    void shouldHaveNoBeanOfTheAgentRuntimeWhenTheServerRunsWithoutAgents() {
        assertThat(RuntimeRole.enabled(application.getEnvironment())).containsExactly(RuntimeRole.SERVER);
        assertThat(application.getEnvironment().getProperty(RuntimeRole.AGENT_ENABLED_PROPERTY, Boolean.class))
                .isFalse();
        assertThat(application.getBeanNamesForType(SandboxDispatcher.class)).isEmpty();
        assertThat(application.getBeanNamesForType(KubernetesSandboxProperties.class))
                .isEmpty();
        assertThat(application.getBeanNamesForType(KubernetesClient.class)).isEmpty();
    }
}

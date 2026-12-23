package de.tum.cit.aet.hephaestus.connections.provider.gitlab.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.client.reactive.ClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;

@Tag("unit")
class GitLabWebClientConfigurationTest {
    private final ApplicationContextRunner context =
            new ApplicationContextRunner().withUserConfiguration(GitLabWebClientConfiguration.class);

    @Test
    void shouldRequireNoClientWhenGitLabIsDisabled() {
        context.run(started -> assertThat(started).doesNotHaveBean(GitLabWebClients.class));
    }

    @Test
    void shouldApplyTheEndpointPolicyWithoutStartingWork() {
        var policy = mock(ScmServerEndpointPolicy.class);
        var connector = mock(ClientHttpConnector.class);
        var builder = mock(WebClient.Builder.class);
        when(policy.connector()).thenReturn(connector);
        when(builder.clientConnector(connector)).thenReturn(builder);

        context.withPropertyValues("hephaestus.integration.gitlab.enabled=true")
                .withBean(ScmServerEndpointPolicy.class, () -> policy)
                .withBean(WebClient.Builder.class, () -> builder)
                .run(started -> {
                    assertThat(started.getBean(GitLabWebClients.class).builder())
                            .isSameAs(builder);
                    verify(builder).clientConnector(connector);
                });
    }
}

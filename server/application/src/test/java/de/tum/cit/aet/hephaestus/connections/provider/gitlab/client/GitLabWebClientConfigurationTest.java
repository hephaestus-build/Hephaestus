package de.tum.cit.aet.hephaestus.connections.provider.gitlab.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Duration;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.client.reactive.ClientHttpConnector;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

@Tag("unit")
class GitLabWebClientConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(GitLabWebClientConfiguration.class)
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new);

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
        when(builder.filter(any())).thenReturn(builder);

        context.withPropertyValues("hephaestus.integration.gitlab.enabled=true")
                .withBean(ScmServerEndpointPolicy.class, () -> policy)
                .withBean(WebClient.Builder.class, () -> builder)
                .run(started -> {
                    assertThat(started.getBean(GitLabWebClients.class).builder())
                            .isSameAs(builder);
                    verify(builder).clientConnector(connector);
                });
    }

    @ParameterizedTest
    @CsvSource({
        "429, Retry-After, 60, 1",
        "429, X-Other, 1, 1",
        "403, Retry-After, 60, 1",
        "403, X-Other, 1, 0",
        "200, RateLimit-Remaining, 0, 0",
        "502, X-Other, 1, 0"
    })
    void shouldCountEachLimitThatGitLabSends(int status, String header, String value, int limits) throws IOException {
        var policy = mock(ScmServerEndpointPolicy.class);
        when(policy.connector()).thenReturn(new ReactorClientHttpConnector());
        try (var gitlab = new MockWebServer()) {
            gitlab.enqueue(new MockResponse.Builder()
                    .code(status)
                    .addHeader(header, value)
                    .build());
            gitlab.start();

            context.withPropertyValues("hephaestus.integration.gitlab.enabled=true")
                    .withBean(ScmServerEndpointPolicy.class, () -> policy)
                    .withBean(WebClient.Builder.class, WebClient::builder)
                    .run(started -> {
                        started.getBean(GitLabWebClients.class)
                                .builder()
                                .build()
                                .get()
                                .uri(gitlab.url("/api/v4/version").uri())
                                .exchangeToMono(ClientResponse::releaseBody)
                                .block(Duration.ofSeconds(10));

                        assertThat(started.getBean(MeterRegistry.class)
                                        .counter("gitlab.limits.received")
                                        .count())
                                .isEqualTo(limits);
                    });
        }
    }
}

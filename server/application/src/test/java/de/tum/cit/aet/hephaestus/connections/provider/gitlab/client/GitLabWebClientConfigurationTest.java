package de.tum.cit.aet.hephaestus.connections.provider.gitlab.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.platform.http.SsrfGuardedResolverGroup;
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
import org.springframework.context.ApplicationContext;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;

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
    void shouldReachNoAddressThatTheEndpointPolicyRefuses() throws IOException {
        var policy = mock(ScmServerEndpointPolicy.class);
        when(policy.resolverGroup()).thenReturn(SsrfGuardedResolverGroup.INSTANCE);
        try (var internal = new MockWebServer()) {
            internal.enqueue(new MockResponse.Builder().code(200).build());
            internal.start();

            context.withPropertyValues("hephaestus.integration.gitlab.enabled=true")
                    .withBean(ScmServerEndpointPolicy.class, () -> policy)
                    .withBean(WebClient.Builder.class, WebClient::builder)
                    .run(started -> assertThatThrownBy(() -> ask(started, internal))
                            .isInstanceOf(WebClientRequestException.class));

            assertThat(internal.getRequestCount()).isZero();
        }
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
        when(policy.resolverGroup()).thenReturn(SsrfGuardedResolverGroup.LOOPBACK_EXEMPT_INSTANCE);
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
                        ask(started, gitlab);

                        assertThat(started.getBean(MeterRegistry.class)
                                        .counter("gitlab.limits.received")
                                        .count())
                                .isEqualTo(limits);
                    });
        }
    }

    private static void ask(ApplicationContext started, MockWebServer server) {
        started.getBean(GitLabWebClients.class)
                .builder()
                .build()
                .get()
                .uri(server.url("/api/v4/version").uri())
                .exchangeToMono(ClientResponse::releaseBody)
                .block(Duration.ofSeconds(10));
    }
}

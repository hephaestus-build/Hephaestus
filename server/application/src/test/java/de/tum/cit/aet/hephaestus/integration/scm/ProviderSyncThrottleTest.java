package de.tum.cit.aet.hephaestus.integration.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IntegrationAttentionService;
import de.tum.cit.aet.hephaestus.core.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.core.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.core.egress.ProviderGraphQlThrottle;
import de.tum.cit.aet.hephaestus.integration.core.egress.SilentModeGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.integration.core.egress.SilentModeGraphQlInterceptor;
import de.tum.cit.aet.hephaestus.integration.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.integration.scm.github.credentials.GitHubCredentialRefusalFilter;
import de.tum.cit.aet.hephaestus.integration.scm.github.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabRateLimitTracker;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.graphql.GitLabGraphQlConfig;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ProviderReply;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ProviderSyncThrottleTest {

    private static final Duration WAIT = Duration.ofMinutes(40);
    private static final String QUERY = "query { viewer { id } }";
    private static final String ANSWER = """
            {"data":{"viewer":{"id":"123"}}}
            """;

    @ParameterizedTest
    @ValueSource(strings = {"github", "gitlab"})
    void ordinarySyncDoesNotSendBeforeTheProviderDeadline(String provider) {
        var clock = MutableClock.atFixedInstant();
        var deadline = clock.instant().plus(WAIT);
        var requests = new AtomicInteger();
        var builders = WebClient.builder()
                .exchangeFunction(request -> Mono.fromSupplier(() -> {
                    if (requests.incrementAndGet() == 1) {
                        return provider.equals("github")
                                ? response(HttpStatus.OK, """
                                {"data":{"viewer":null},
                                 "errors":[{"type":"NOT_FOUND","path":["viewer"],"message":"Hidden"},
                                           {"type":"FORBIDDEN","message":"Abuse detection"}]}
                                """)
                                        .header(HttpHeaders.RETRY_AFTER, "2400")
                                        .build()
                                : response(HttpStatus.TOO_MANY_REQUESTS, "{}")
                                        .header(HttpHeaders.RETRY_AFTER, "2400")
                                        .build();
                    }
                    return response(HttpStatus.OK, ANSWER).build();
                }));
        var client = client(provider, clock, builders)
                .mutate()
                .url("https://provider.example.test/graphql")
                .header(HttpHeaders.AUTHORIZATION, "Bearer original")
                .build();

        assertThat(throttle(client).until()).isEqualTo(deadline);
        assertThat(requests.get()).isEqualTo(1);
        clock.advance(WAIT.minusSeconds(1));
        assertThat(throttle(client).until()).isEqualTo(deadline);
        assertThat(requests.get()).isEqualTo(1);

        var replacement = client.mutate()
                .headers(headers -> headers.setBearerAuth("replacement"))
                .build();
        assertThat(replacement.document(QUERY).execute().block(Duration.ofSeconds(5)))
                .isNotNull();
        assertThat(requests.get()).isEqualTo(2);

        clock.advance(Duration.ofSeconds(1));
        assertThat(client.document(QUERY).execute().block(Duration.ofSeconds(5)))
                .isNotNull();
        assertThat(requests.get()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"github", "gitlab"})
    void retriesAnOrdinaryPageAfterAShortProviderWait(String provider) {
        var requests = new AtomicInteger();
        var builders = WebClient.builder()
                .exchangeFunction(request -> Mono.fromSupplier(() -> {
                    if (requests.incrementAndGet() == 1) {
                        return (provider.equals("github")
                                        ? response(HttpStatus.OK, """
                            {"errors":[{"type":"RATE_LIMITED","message":"Rate limit exceeded"}]}
                            """)
                                        : response(HttpStatus.TOO_MANY_REQUESTS, "{}"))
                                .header(HttpHeaders.RETRY_AFTER, "1")
                                .build();
                    }
                    return response(HttpStatus.OK, ANSWER).build();
                }));
        var client = client(provider, Clock.systemUTC(), builders)
                .mutate()
                .url("https://provider.example.test/graphql")
                .build();

        var answer = ScmGraphQlRead.execute(client.document(QUERY), Duration.ofSeconds(5));

        assertThat(answer).isNotNull();
        assertThat(requests.get()).isEqualTo(2);
    }

    @Test
    void keepsTheInstallationDeadlineAcrossTokenRefresh() {
        var clock = MutableClock.atFixedInstant();
        var requests = new AtomicInteger();
        var builders = WebClient.builder().exchangeFunction(request -> {
            requests.incrementAndGet();
            return Mono.just(response(HttpStatus.TOO_MANY_REQUESTS, "{}")
                    .header(HttpHeaders.RETRY_AFTER, "2400")
                    .build());
        });
        var factory =
                new SilentModeGraphQlClientFactory(new SilentModeGraphQlInterceptor(mock(OutboundEgressGuard.class)));
        var base = client("github", clock, builders)
                .mutate()
                .url("https://provider.example.test/graphql")
                .build();
        var installation = factory.withAttribute(base, ProviderGraphQlThrottle.INSTALLATION_ATTRIBUTE, 42L);

        assertThat(throttle(factory.withBearerToken(installation, "first")).until())
                .isEqualTo(clock.instant().plus(WAIT));
        assertThat(throttle(factory.withBearerToken(installation, "second")).until())
                .isEqualTo(clock.instant().plus(WAIT));
        assertThat(requests.get()).isEqualTo(1);
    }

    private static ProviderReply.ThrottleException throttle(HttpGraphQlClient client) {
        var failure = catchThrowable(() -> client.document(QUERY).execute().block(Duration.ofSeconds(5)));
        assertThat(failure).isNotNull();
        var throttle = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
        assertThat(throttle).isNotNull();
        return throttle;
    }

    private static ClientResponse.Builder response(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body);
    }

    private static HttpGraphQlClient client(String provider, Clock clock, WebClient.Builder builders) {
        var metrics = new SimpleMeterRegistry();
        var mapper = JsonMapper.builder().build();
        var factory =
                new SilentModeGraphQlClientFactory(new SilentModeGraphQlInterceptor(mock(OutboundEgressGuard.class)));
        if (provider.equals("github")) {
            var config = new GitHubGraphQlConfig(metrics, clock);
            var refusalFilter = new GitHubCredentialRefusalFilter(mock(IntegrationAttentionService.class));
            return config.gitHubGraphQlClient(config.gitHubGraphQlWebClient(mapper, builders, refusalFilter), factory);
        }
        var endpoints = new ScmServerEndpointPolicy(
                new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of()));
        var config = new GitLabGraphQlConfig(new GitLabRateLimitTracker(metrics), endpoints, clock);
        return config.gitLabGraphQlClient(config.gitLabGraphQlWebClient(mapper, builders), factory);
    }
}

package de.tum.cit.aet.hephaestus.work.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.work.scm.github.credentials.GitHubCredentialRefusalFilter;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabRateLimitTracker;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGraphQlConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.SocketEffect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * A write that got no clear answer may have arrived. Only the writer can find out, by reading the provider, so the
 * client sends each mutation at most once. A read has no such risk, and the client repeats it.
 */
class ProviderWriteOnceTest extends BaseUnitTest {

    /** Longer than the first wait of either retry, so a repeated write would arrive within it. */
    private static final Duration PATIENCE = Duration.ofSeconds(12);

    private static final String MUTATION = "mutation AddThing { addThing { id } }";
    private static final String QUERY = "query ReadThing { thing { id } }";

    private final MockWebServer provider = new MockWebServer();

    enum Provider {
        GITHUB,
        GITLAB
    }

    @BeforeEach
    void start() throws Exception {
        provider.start(InetAddress.getLoopbackAddress(), 0);
    }

    @AfterEach
    void stop() {
        provider.close();
    }

    @ParameterizedTest
    @EnumSource
    void shouldSendAMutationOnceWhenTheProviderAnswersWithAServerError(Provider kind) {
        provider.enqueue(new MockResponse.Builder().code(502).build());
        provider.enqueue(answer());

        assertWriteFailsAsAnOutage(kind);

        assertThat(provider.getRequestCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource
    void shouldSendAMutationOnceWhenTheConnectionBreaksBeforeTheAnswer(Provider kind) {
        provider.enqueue(new MockResponse.Builder()
                .onResponseStart(SocketEffect.ShutdownConnection.INSTANCE)
                .build());
        provider.enqueue(answer());

        assertWriteFailsAsAnOutage(kind);

        assertThat(provider.getRequestCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource
    void shouldRepeatAQueryWhenTheConnectionBreaksBeforeTheAnswer(Provider kind) {
        provider.enqueue(new MockResponse.Builder()
                .onResponseStart(SocketEffect.ShutdownConnection.INSTANCE)
                .build());
        provider.enqueue(answer());

        assertThat(client(kind).document(QUERY).execute().block(PATIENCE)).isNotNull();

        assertThat(provider.getRequestCount()).isEqualTo(2);
    }

    /** The failure must stay one that the durable work above the client survives. */
    private void assertWriteFailsAsAnOutage(Provider kind) {
        var write = client(kind).document(MUTATION).operationName("AddThing");

        assertThatThrownBy(() -> write.execute().block(PATIENCE))
                .satisfies(failure ->
                        assertThat(TransientFailures.isTransient(failure)).isTrue());
    }

    private static MockResponse answer() {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body("{\"data\":{}}")
                .build();
    }

    /** The client as the application builds it, with the address of the test server. */
    private HttpGraphQlClient client(Provider kind) {
        String origin = "http://127.0.0.1:" + provider.getPort();
        var factory = new ProviderGraphQlClientFactory();
        var mapper = JsonMapper.builder().build();
        var metrics = new SimpleMeterRegistry();
        HttpGraphQlClient client = switch (kind) {
            case GITHUB -> {
                var config = new GitHubGraphQlConfig(metrics, Clock.systemUTC());
                var refusals = new GitHubCredentialRefusalFilter(mock(ConnectionProblemRecorder.class));
                yield config.gitHubGraphQlClient(
                        config.gitHubGraphQlWebClient(mapper, WebClient.builder(), refusals), factory);
            }
            case GITLAB -> {
                var environment = new MockEnvironment().withProperty("hephaestus.e2e.scm-origin", origin);
                environment.setActiveProfiles("e2e");
                var endpoints = new ScmServerEndpointPolicy(
                        environment, WebClient.builder(), new ScmEgressProperties(List.of()));
                var config = new GitLabGraphQlConfig(
                        new GitLabRateLimitTracker(metrics), endpoints, Clock.systemUTC(), metrics);
                yield config.gitLabGraphQlClient(config.gitLabGraphQlWebClient(mapper, WebClient.builder()), factory);
            }
        };
        return factory.withWriteGuard(factory.withBearerToken(client, origin + "/graphql", "token"), operation -> {});
    }
}

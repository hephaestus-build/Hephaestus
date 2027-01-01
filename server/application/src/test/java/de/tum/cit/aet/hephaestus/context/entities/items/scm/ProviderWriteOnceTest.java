package de.tum.cit.aet.hephaestus.context.entities.items.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.SocketEffect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;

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
        return switch (kind) {
            case GITHUB -> {
                var address = URI.create(origin + "/graphql");
                ExchangeFilterFunction http = (request, next) ->
                        next.exchange(ClientRequest.from(request).url(address).build());
                yield GitHubCallsFixture.over(http, "token").ofWorkspace(1L).graphQl(PATIENCE, operation -> {});
            }
            case GITLAB ->
                GitLabCallsFixture.over(GitLabCallsFixture.connected(1L, origin, "token"), WebClient::builder)
                        .ofWorkspace(1L)
                        .graphQl(PATIENCE, operation -> {});
        };
    }
}

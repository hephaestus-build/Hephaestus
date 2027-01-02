package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/** The real client and token service over a GitHub that answers from a list and remembers who asked. */
abstract class AbstractGitHubCallsTest extends BaseUnitTest {
    static final Duration LONGEST = Duration.ofSeconds(5);
    static final long INSTALLATION = 77L;

    final MutableClock clock = MutableClock.atFixedInstant();
    final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    final ConnectedWorkspaces connections = new ConnectedWorkspaces();
    final ConnectionProblemRecorder problems = mock(ConnectionProblemRecorder.class);

    /** The tokens of the requests that reached GitHub, in order. */
    final List<String> asked = new ArrayList<>();

    final List<String> addresses = new ArrayList<>();

    final Queue<ClientResponse> answers = new ArrayDeque<>();
    int mints;
    int failedMints;
    HttpStatus mintStatus = HttpStatus.CREATED;
    boolean mintAnswers = true;
    GitHubClient calls;

    @BeforeEach
    void startGitHub() throws Exception {
        var limits = new GitHubLimits(new ProviderLimits(clock), metrics, clock);
        var tokens = new GitHubAppTokenService(
                GitHubAppCallsFixture.over(
                        (request, _) -> mintAnswers ? Mono.fromSupplier(this::mint) : Mono.never(),
                        new GitHubAppKey(
                                new GitHubProperties(new GitHubProperties.App(7, null, pem(), null, null, null))),
                        limits),
                mock(ConnectionProblemRecorder.class));
        calls = GitHubCallsFixture.over(
                (request, _) -> Mono.fromSupplier(() -> {
                    String authorization =
                            Objects.requireNonNullElse(request.headers().getFirst(HttpHeaders.AUTHORIZATION), "");
                    assertThat(authorization).startsWith("Bearer ");
                    asked.add(authorization.substring("Bearer ".length()));
                    addresses.add(request.url().toString());
                    return answers.isEmpty() ? answer(HttpStatus.OK, "{}").build() : answers.remove();
                }),
                new GitHubCredentials(connections, tokens, problems),
                GitHubCallsFixture.NO_MODEL,
                limits);
    }

    double received() {
        return metrics.counter("github.limits.received").count();
    }

    void connect(long workspaceId, Row access) {
        connections.connect(workspaceId, access);
    }

    static Row app(long connectionId) {
        return new Row(ActiveConnectionFixtures.gitHubApp(connectionId, INSTALLATION), null);
    }

    static Row token(long connectionId, long lifecycleGeneration, String token) {
        return new Row(
                ActiveConnectionFixtures.withGrant(
                        ActiveConnectionFixtures.gitHubToken(connectionId, "https://github.com"),
                        new ConnectionFencingToken(
                                connectionId, IntegrationKind.GITHUB, lifecycleGeneration, token.hashCode())),
                new BearerToken(token, null));
    }

    static ClientResponse.Builder answer(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .body(body);
    }

    private ClientResponse mint() {
        mints++;
        if (mints <= failedMints) return answer(HttpStatus.BAD_GATEWAY, "{}").build();
        return answer(
                        mintStatus,
                        "{\"token\":\"minted-" + mints + "\",\"expires_at\":\""
                                + Instant.now().plus(Duration.ofHours(1)) + "\"}")
                .build();
    }

    private static String pem() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder()
                        .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
    }
}

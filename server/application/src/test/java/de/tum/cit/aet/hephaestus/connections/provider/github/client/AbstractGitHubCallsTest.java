package de.tum.cit.aet.hephaestus.connections.provider.github.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** The real client and token service over a GitHub that answers from a list and remembers who asked. */
abstract class AbstractGitHubCallsTest extends BaseUnitTest {
    static final Duration LONGEST = Duration.ofSeconds(5);
    static final long INSTALLATION = 77L;

    final MutableClock clock = MutableClock.atFixedInstant();
    final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    final SourceCredentials connections = mock(SourceCredentials.class);
    final ConnectionProblemRecorder problems = mock(ConnectionProblemRecorder.class);

    /** The tokens of the requests that reached GitHub, in order. */
    final List<String> asked = new ArrayList<>();

    final List<String> addresses = new ArrayList<>();

    final Queue<ClientResponse> answers = new ArrayDeque<>();
    int mints;
    int failedMints;
    HttpStatus mintStatus = HttpStatus.CREATED;
    boolean mintAnswers = true;
    GitHubCalls calls;

    @BeforeEach
    void startGitHub() throws Exception {
        var limits = new GitHubLimits(new ProviderLimits(clock), metrics, clock);
        var tokens = new GitHubAppTokenService(GitHubAppCallsFixture.over(
                WebClient.builder()
                        .exchangeFunction(request -> mintAnswers ? Mono.fromSupplier(this::mint) : Mono.never()),
                new GitHubAppKey(new GitHubProperties(new GitHubProperties.App(7, null, pem(), null, null, null))),
                limits));
        calls = GitHubCallsFixture.over(
                WebClient.builder()
                        .exchangeFunction(request -> Mono.fromSupplier(() -> {
                            String authorization = Objects.requireNonNullElse(
                                    request.headers().getFirst(HttpHeaders.AUTHORIZATION), "");
                            assertThat(authorization).startsWith("Bearer ");
                            asked.add(authorization.substring("Bearer ".length()));
                            addresses.add(request.url().toString());
                            return answers.isEmpty()
                                    ? answer(HttpStatus.OK, "{}").build()
                                    : answers.remove();
                        })),
                new GitHubCredentials(connections, tokens, problems),
                GitHubCallsFixture.NO_MODEL,
                limits);
    }

    double received() {
        return metrics.counter("github.limits.received").count();
    }

    void connect(long workspaceId, SourceAccess access) {
        when(connections.withToken(workspaceId)).thenReturn(Optional.of(access));
    }

    static SourceAccess app(long connectionId) {
        return new SourceAccess(SourceConnectionFixtures.gitHubApp(connectionId, INSTALLATION), null);
    }

    static SourceAccess token(long connectionId, long lifecycleGeneration, String token) {
        return new SourceAccess(
                SourceConnectionFixtures.withGrant(
                        SourceConnectionFixtures.gitHubToken(connectionId, "https://github.com"),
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

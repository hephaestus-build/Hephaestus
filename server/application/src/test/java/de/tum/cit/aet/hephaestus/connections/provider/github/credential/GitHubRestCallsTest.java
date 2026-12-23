package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubLimits;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubProperties;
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
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

/** The real client and token service over a GitHub that answers from a list and remembers who asked. */
class GitHubRestCallsTest extends BaseUnitTest {
    private static final Duration LONGEST = Duration.ofSeconds(5);
    private static final long INSTALLATION = 77L;

    private final MutableClock clock = MutableClock.atFixedInstant();
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final SourceCredentials connections = mock(SourceCredentials.class);
    private final ConnectionProblemRecorder problems = mock(ConnectionProblemRecorder.class);

    /** The tokens of the requests that reached GitHub, in order. */
    private final List<String> asked = new ArrayList<>();

    private final List<String> addresses = new ArrayList<>();

    private final Queue<ClientResponse> answers = new ArrayDeque<>();
    private int mints;
    private int failedMints;
    private HttpStatus mintStatus = HttpStatus.CREATED;
    private GitHubCalls calls;

    @BeforeEach
    void setUp() throws Exception {
        var limits = new GitHubLimits(new ProviderLimits(clock), metrics, clock);
        calls = new GitHubRestCalls(
                connections,
                new GitHubAppTokenService(
                        new GitHubProperties(new GitHubProperties.App(7, null, pem(), null, null, null)),
                        WebClient.builder().exchangeFunction(request -> Mono.fromSupplier(this::mint)),
                        limits),
                problems,
                limits,
                ProviderReadsFixture.withoutWaits(),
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
                        })));
    }

    @Test
    void shouldMintAgainWhenGitHubRefusesAnInstallationTokenAndReportNothing() {
        connect(1L, app(10L));
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        assertThat(read(calls.ofWorkspace(1L))).isEqualTo("{}");

        assertThat(asked).containsExactly("minted-1", "minted-2");
        verifyNoInteractions(problems);
    }

    @Test
    void shouldEndTheReadWhenGitHubRefusesTheNewTokenToo() {
        connect(1L, app(10L));
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        assertThatThrownBy(() -> read(calls.ofWorkspace(1L)))
                .isInstanceOf(WebClientResponseException.Unauthorized.class);

        assertThat(asked).containsExactly("minted-1", "minted-2");
        assertThat(mints).isEqualTo(2);
        verifyNoInteractions(problems);
    }

    @Test
    void shouldReportNoConnectionWhenGitHubRefusesTheKeyOfTheApp() {
        connect(1L, app(10L));
        mintStatus = HttpStatus.UNAUTHORIZED;

        assertThatThrownBy(() -> read(calls.ofWorkspace(1L)))
                .hasRootCauseInstanceOf(WebClientResponseException.Unauthorized.class);

        assertThat(mints).isEqualTo(1);
        assertThat(asked).isEmpty();
        verifyNoInteractions(problems);
    }

    @Test
    void shouldReportTheStoredTokenThatARestCallFindsRefused() {
        connect(1L, token(10L, 0L, "stored"));
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        assertThatThrownBy(() -> read(calls.ofWorkspace(1L)))
                .isInstanceOf(WebClientResponseException.Unauthorized.class);

        assertThat(asked).containsExactly("stored");
        verify(problems).observeCredential(IntegrationKind.GITHUB, 1L, "stored", true);
    }

    @Test
    void shouldReportNothingAboutATokenThatNoConnectionStores() {
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        assertThatThrownBy(() -> read(calls.ofToken("new")))
                .isInstanceOf(WebClientResponseException.Unauthorized.class);

        verifyNoInteractions(problems);
    }

    @Test
    void shouldSendNothingForTheNextPageAfterAReconnect() {
        connect(1L, token(10L, 0L, "first"));
        var github = calls.ofWorkspace(1L);
        read(github);

        connect(1L, token(10L, 1L, "second"));

        assertThatThrownBy(() -> read(github)).isInstanceOf(ConnectionEndedException.class);
        assertThat(asked).containsExactly("first");
    }

    @Test
    void shouldReadTheNextPageWithARenewedToken() {
        connect(1L, token(10L, 0L, "first"));
        var github = calls.ofWorkspace(1L);
        read(github);

        connect(1L, token(10L, 0L, "renewed"));
        read(github);

        assertThat(asked).containsExactly("first", "renewed");
    }

    @Test
    void shouldShareTheWaitBetweenTwoWorkspacesOfOneInstallation() {
        connect(1L, app(10L));
        connect(2L, app(11L));
        answers.add(answer(HttpStatus.FORBIDDEN, "{}")
                .header(HttpHeaders.RETRY_AFTER, "60")
                .build());
        var until = clock.instant().plusSeconds(60);
        assertThatThrownBy(() -> read(calls.ofWorkspace(1L))).isInstanceOf(ProviderReply.ThrottleException.class);

        assertThatThrownBy(() -> read(calls.ofWorkspace(2L)))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(until));
        assertThat(asked).hasSize(1);
        assertThat(read(calls.ofToken("another credential"))).isEqualTo("{}");

        clock.advance(Duration.ofSeconds(60));
        assertThat(read(calls.ofWorkspace(2L))).isEqualTo("{}");
        assertThat(received()).isEqualTo(1);
    }

    /** The next call asks under the name that the answer was stored under, also when the count is not {@code core}. */
    @ParameterizedTest
    @CsvSource({"core, /user", "search, /search/issues?q=a"})
    void shouldWaitForTheNewWindowWhenACountIsSpent(String resource, String path) {
        Instant reset = clock.instant().plusSeconds(600);
        answers.add(answer(HttpStatus.FORBIDDEN, "{}")
                .header("X-RateLimit-Remaining", "0")
                .header("X-RateLimit-Reset", Long.toString(reset.getEpochSecond()))
                .header("X-RateLimit-Resource", resource)
                .build());
        var github = calls.ofToken("token");
        assertThatThrownBy(() -> github.read(LONGEST, String.class, path))
                .isInstanceOf(ProviderReply.ThrottleException.class);

        assertThatThrownBy(() -> github.read(LONGEST, String.class, path))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(reset));
        assertThat(asked).hasSize(1);
    }

    @Test
    void shouldWaitLongerWhenASecondaryLimitWithoutATimeRepeats() {
        var github = calls.ofToken("token");
        for (int minutes : List.of(1, 2, 4)) {
            clock.advance(Duration.ofSeconds(1));
            answers.add(secondaryLimit());
            var until = clock.instant().plus(Duration.ofMinutes(minutes));
            assertThatThrownBy(() -> read(github))
                    .isInstanceOfSatisfying(
                            ProviderReply.ThrottleException.class,
                            limited -> assertThat(limited.until()).isEqualTo(until));
            clock.advance(Duration.ofMinutes(minutes));
        }
        assertThat(received()).isEqualTo(3);
    }

    @Test
    void shouldKeepTheGrowingWaitWhenGitHubRefusesTheTokenInBetween() {
        var github = calls.ofToken("token");
        clock.advance(Duration.ofSeconds(1));
        answers.add(secondaryLimit());
        assertThatThrownBy(() -> read(github)).isInstanceOf(ProviderReply.ThrottleException.class);
        clock.advance(Duration.ofMinutes(1));
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());
        assertThatThrownBy(() -> read(github)).isInstanceOf(WebClientResponseException.Unauthorized.class);
        clock.advance(Duration.ofSeconds(1));

        answers.add(secondaryLimit());

        var until = clock.instant().plus(Duration.ofMinutes(2));
        assertThatThrownBy(() -> read(github))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(until));
    }

    @Test
    void shouldRepeatAReadAfterAnOutageAndGiveUpAfterTheThirdAttempt() {
        var github = calls.ofToken("token");
        answers.add(answer(HttpStatus.BAD_GATEWAY, "{}").build());
        assertThat(read(github)).isEqualTo("{}");
        assertThat(asked).hasSize(2);

        for (int attempt = 0; attempt < 4; attempt++) {
            answers.add(answer(HttpStatus.BAD_GATEWAY, "{}").build());
        }
        assertThatThrownBy(() -> read(github)).isInstanceOf(WebClientResponseException.BadGateway.class);
        assertThat(asked).hasSize(5);
        assertThat(received()).isZero();
    }

    @Test
    void shouldReadAfterAnOutageWhileMinting() {
        connect(1L, app(10L));
        failedMints = 2;

        assertThat(read(calls.ofWorkspace(1L))).isEqualTo("{}");

        assertThat(asked).containsExactly("minted-3");
    }

    @Test
    void shouldNotSendTheTokenToAnotherServerThatALinkNames() {
        var github = calls.ofToken("token");

        assertThatThrownBy(() -> github.read(LONGEST, String.class, "https://api.github.com.example.test/user"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(asked).isEmpty();
    }

    @Test
    void shouldFollowALinkOfGitHubAsItIsAndEncodeAValueOfTheCaller() {
        var github = calls.ofToken("token");
        String link = "https://api.github.com/user/repos?after=Y3Vyc29y%3D%3D";

        github.read(LONGEST, String.class, link);
        github.read(LONGEST, String.class, "/users/{login}", "a/b");

        assertThat(addresses).containsExactly(link, "https://api.github.com/users/a%2Fb");
    }

    @Test
    void shouldSendAWriteOnceWhenNobodyKnowsWhetherItArrived() {
        answers.add(answer(HttpStatus.BAD_GATEWAY, "{}").build());

        assertThatThrownBy(() -> send(calls.ofInstallation(INSTALLATION), operation -> {}))
                .isInstanceOf(WebClientResponseException.BadGateway.class);

        assertThat(asked).hasSize(1);
    }

    @Test
    void shouldNotTakeARedirectForAWriteThatGitHubCarriedOut() {
        answers.add(answer(HttpStatus.MOVED_PERMANENTLY, "{}")
                .header(HttpHeaders.LOCATION, "https://api.github.com/items/2")
                .build());

        assertThatThrownBy(() -> send(calls.ofToken("token"), operation -> {}))
                .isInstanceOfSatisfying(
                        WebClientResponseException.class,
                        redirect -> assertThat(redirect.getStatusCode()).isEqualTo(HttpStatus.MOVED_PERMANENTLY));

        assertThat(asked).hasSize(1);
    }

    @Test
    void shouldNotRepeatAWriteWithARefusedTokenButMintForTheNextOne() {
        var github = calls.ofInstallation(INSTALLATION);
        answers.add(answer(HttpStatus.UNAUTHORIZED, "{}").build());

        assertThatThrownBy(() -> send(github, operation -> {}))
                .isInstanceOf(WebClientResponseException.Unauthorized.class);
        assertThat(asked).containsExactly("minted-1");

        send(github, operation -> {});
        assertThat(asked).containsExactly("minted-1", "minted-2");
    }

    @Test
    void shouldSendNothingWhenTheWriterRefuses() {
        var held = new IllegalStateException("held");
        var operations = new ArrayList<String>();

        assertThatThrownBy(() -> send(calls.ofToken("token"), operation -> {
                    operations.add(operation);
                    throw held;
                }))
                .isSameAs(held);

        assertThat(operations).containsExactly("test.create");
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldHoldAWriteWhileALimitThatAReadMetStillRuns() {
        var github = calls.ofToken("token");
        answers.add(answer(HttpStatus.FORBIDDEN, "{}")
                .header(HttpHeaders.RETRY_AFTER, "60")
                .build());
        assertThatThrownBy(() -> read(github)).isInstanceOf(ProviderReply.ThrottleException.class);

        assertThatThrownBy(() -> send(github, operation -> {})).isInstanceOf(ProviderReply.ThrottleException.class);

        assertThat(asked).hasSize(1);
    }

    private static void send(GitHubCalls.Access github, ProviderWriteGuard guard) {
        github.send(
                LONGEST, guard, "test.create", HttpMethod.POST, Map.of("title", "a"), String.class, "/items/{id}", 1);
    }

    private static String read(GitHubCalls.Access github) {
        String body = github.read(LONGEST, String.class, "/user/{id}", 1).getBody();
        assertThat(body).isNotNull();
        return body;
    }

    private double received() {
        return metrics.counter("github.limits.received").count();
    }

    private void connect(long workspaceId, SourceAccess access) {
        when(connections.withToken(workspaceId)).thenReturn(Optional.of(access));
    }

    private static SourceAccess app(long connectionId) {
        return new SourceAccess(SourceConnectionFixtures.gitHubApp(connectionId, INSTALLATION), null);
    }

    private static SourceAccess token(long connectionId, long lifecycleGeneration, String token) {
        return new SourceAccess(
                SourceConnectionFixtures.withGrant(
                        SourceConnectionFixtures.gitHubToken(connectionId, "https://github.com"),
                        new ConnectionFencingToken(
                                connectionId, IntegrationKind.GITHUB, lifecycleGeneration, token.hashCode())),
                new BearerToken(token, null));
    }

    /** A limit that names no time. */
    private static ClientResponse secondaryLimit() {
        return answer(HttpStatus.FORBIDDEN, "{\"message\":\"You have exceeded a secondary rate limit\"}")
                .header("X-RateLimit-Remaining", "4000")
                .build();
    }

    private static ClientResponse.Builder answer(HttpStatus status, String body) {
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

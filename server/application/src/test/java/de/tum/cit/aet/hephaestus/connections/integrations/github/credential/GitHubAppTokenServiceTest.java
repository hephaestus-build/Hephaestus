package de.tum.cit.aet.hephaestus.connections.integrations.github.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.github.benmanes.caffeine.cache.Ticker;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PinnedParks;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.SocketEffect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

class GitHubAppTokenServiceTest extends BaseUnitTest {

    private final AtomicInteger mints = new AtomicInteger();
    private final ConnectionProblemRecorder problems = mock(ConnectionProblemRecorder.class);

    /** GitHub answers each mint after a moment, as a real call waits on the network. */
    private GitHubAppTokenService service() {
        return service((request, _) -> {
            mints.incrementAndGet();
            return Mono.delay(Duration.ofMillis(50)).map(_ -> token("ghs_test", Duration.ofHours(1)));
        });
    }

    private static ClientResponse token(String token, Duration validity) {
        return ClientResponse.create(HttpStatus.CREATED)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body("{\"token\":\"" + token + "\",\"expires_at\":\""
                        + Instant.now().plus(validity) + "\"}")
                .build();
    }

    private GitHubAppTokenService service(ExchangeFilterFunction github) {
        return service(github, Clock.systemUTC());
    }

    private GitHubAppTokenService service(ExchangeFilterFunction github, Clock clock) {
        return new GitHubAppTokenService(GitHubAppCallsFixture.over(github, clock), problems);
    }

    /** Callers on virtual threads mint a token; no park while it is minted may pin one to its carrier. */
    @Test
    void shouldMintATokenWithoutPinningTheVirtualThreadThatAsks() throws Exception {
        var tokens = service();

        assertThat(PinnedParks.during(
                        () -> assertThat(tokens.installationToken(11)).isEqualTo("ghs_test")))
                .as("pinned parks while the token was minted")
                .isEmpty();
        assertThat(tokens.installationToken(11)).as("the cached token").isEqualTo("ghs_test");
        assertThat(mints).hasValue(1);
    }

    /** The manifest declares TOKEN_REFRESH for GitHub. This is the action behind it. */
    @Test
    void shouldAnswerWithANewTokenWhenTheOldOneIsAboutToEnd() {
        var validity = new AtomicReference<>(Duration.ofSeconds(20));
        var tokens = service((request, _) -> Mono.just(token("ghs_" + mints.incrementAndGet(), validity.get())));
        String ending = tokens.installationToken(11);

        validity.set(Duration.ofHours(1));
        String renewed = tokens.installationToken(11);

        assertThat(renewed).isNotEqualTo(ending).isEqualTo("ghs_" + mints.get());
        assertThat(tokens.installationToken(11)).as("the new token is kept").isEqualTo(renewed);
    }

    @ParameterizedTest
    @CsvSource({"Organization, orgs", "User, users"})
    void shouldAskForTheInstallationAtTheCurrentLogin(String type, String path) {
        List<String> requests = new ArrayList<>();
        var tokens = service((request, _) -> {
            String uri = request.url().getPath();
            requests.add(uri);
            if (uri.equals("/user/102")) {
                assertThat(request.headers().containsHeader(HttpHeaders.AUTHORIZATION))
                        .isFalse();
                return Mono.just(account(102, "current", type));
            }
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer app-jwt");
            return Mono.just(json("{\"id\":505,\"account\":{\"id\":102}}"));
        });

        assertThat(tokens.installedOnAccount(102)).isTrue();
        assertThat(requests).containsExactly("/user/102", "/" + path + "/current/installation");
    }

    @Test
    void shouldConfirmAbsenceOnlyWhileTheLoginStillNamesTheAccount() {
        var requests = new ArrayList<String>();
        var tokens = service((request, _) -> {
            String uri = request.url().getPath();
            requests.add(uri);
            if (uri.equals("/user/102")) return Mono.just(account(102, "team", "Organization"));
            return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
        });

        assertThat(tokens.installedOnAccount(102)).isFalse();
        assertThat(requests).containsExactly("/user/102", "/orgs/team/installation", "/user/102");
    }

    @Test
    void shouldLeaveAbsenceUnconfirmedWhenTheAccountIsRenamedDuringTheLookup() {
        var renamed = new AtomicBoolean();
        var tokens = service((request, _) -> {
            if (request.url().getPath().equals("/user/102")) {
                return Mono.just(account(102, renamed.get() ? "new" : "old", "User"));
            }
            renamed.set(true);
            return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
        });

        assertThatThrownBy(() -> tokens.installedOnAccount(102)).isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void shouldConfirmAbsenceWhenGitHubHasNoAccountWithThatId() {
        var requests = new ArrayList<String>();
        var tokens = service((request, _) -> {
            requests.add(request.url().getPath());
            return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
        });

        assertThat(tokens.installedOnAccount(102)).isFalse();
        assertThat(requests).containsExactly("/user/102");
    }

    @Test
    void shouldRespectThePublicReadLimitWithoutBlockingSignedCalls() {
        var requests = new ArrayList<String>();
        var tokens = service((request, _) -> {
            String path = request.url().getPath();
            requests.add(path);
            if (path.equals("/app/installations/11")) return Mono.just(installation(false));
            return Mono.just(ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, "60")
                    .build());
        });

        assertThatThrownBy(() -> tokens.installedOnAccount(102)).isInstanceOf(UncheckedIOException.class);
        assertThatThrownBy(() -> tokens.installedOnAccount(103)).isInstanceOf(UncheckedIOException.class);
        assertThat(tokens.installation(11).id()).isEqualTo(11);
        assertThat(requests).containsExactly("/user/102", "/app/installations/11");
    }

    @ParameterizedTest
    @ValueSource(strings = {"incomplete", "other", "unknown", "invalid"})
    void shouldLeaveAbsenceUnconfirmedWhenTheAccountIsInvalid(String reply) {
        var tokens = service((request, _) -> {
            if (!request.url().getPath().equals("/user/102")) {
                return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
            }
            return Mono.just(
                    switch (reply) {
                        case "other" -> account(999, "team", "Organization");
                        case "unknown" -> account(102, "team", "Enterprise");
                        case "invalid" -> account(102, "", "User");
                        default -> ClientResponse.create(HttpStatus.NO_CONTENT).build();
                    });
        });

        assertThatThrownBy(() -> tokens.installedOnAccount(102)).isInstanceOf(UncheckedIOException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"id\":505,\"account\":{\"id\":999}}"})
    void shouldRejectAnInstallationThatDoesNotIdentifyTheAccount(String body) {
        var tokens = service((request, _) -> Mono.just(
                request.url().getPath().equals("/user/102") ? account(102, "team", "Organization") : json(body)));

        assertThatThrownBy(() -> tokens.installedOnAccount(102)).isInstanceOf(UncheckedIOException.class);
    }

    private static ClientResponse account(long id, String login, String type) {
        return json("{\"id\":" + id + ",\"login\":\"" + login + "\",\"type\":\"" + type + "\"}");
    }

    private static ClientResponse json(String body) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    /** GitHub sends 403 for a suspended installation, and also when it limits the App. */
    @Test
    void shouldCallAnInstallationSuspendedOnlyWhenTheRefusalIsNoLimit() {
        var limited = new AtomicBoolean(true);
        var clock = MutableClock.atFixedInstant();
        var tokens = service(
                (request, _) -> {
                    if (HttpMethod.GET.equals(request.method())) return Mono.just(installation(true));
                    var refusal = ClientResponse.create(HttpStatus.FORBIDDEN);
                    if (limited.get()) refusal.header(HttpHeaders.RETRY_AFTER, "60");
                    return Mono.just(refusal.build());
                },
                clock);

        assertThatThrownBy(() -> tokens.installationToken(11))
                .isNotInstanceOf(InstallationRefusedException.class)
                .isInstanceOf(TransientFailure.class);

        limited.set(false);
        clock.advance(Duration.ofSeconds(60));
        assertThatThrownBy(() -> tokens.installationToken(11)).isInstanceOf(InstallationSuspendedException.class);
    }

    /** GitHub answers 403 also when, for example, an organization does not allow the IP address of the server. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReportARefusalThatIsNoSuspensionUntilGitHubGivesATokenAgain(boolean installationReadable) {
        var refused = new AtomicBoolean(true);
        var nanos = new AtomicLong();
        var tokens = answering(
                refused,
                () -> installationReadable
                        ? installation(false)
                        : ClientResponse.create(HttpStatus.FORBIDDEN).build(),
                nanos::get);

        for (int call = 0; call < 2; call++) {
            assertThatThrownBy(() -> tokens.installationToken(11))
                    .isExactlyInstanceOf(InstallationRefusedException.class)
                    .hasCauseInstanceOf(WebClientResponseException.Forbidden.class);
        }
        verify(problems).observeInstallation(11, true);

        refused.set(false);
        nanos.addAndGet(Duration.ofMinutes(1).toNanos());
        assertThat(tokens.installationToken(11)).isEqualTo("ghs_test");
        verify(problems).observeInstallation(11, false);
        verifyNoMoreInteractions(problems);
    }

    @Test
    void shouldNameNoReasonWhenGitHubDoesNotTellWhyItRefused() {
        var tokens = answering(
                new AtomicBoolean(true),
                () -> ClientResponse.create(HttpStatus.BAD_GATEWAY).build(),
                () -> 0);

        for (int call = 0; call < 2; call++) {
            assertThatThrownBy(() -> tokens.installationToken(11))
                    .isNotInstanceOf(InstallationRefusedException.class)
                    .satisfies(failure ->
                            assertThat(TransientFailures.isTransient(failure)).isTrue());
        }
        assertThat(mints).as("the next caller asks again").hasValue(2);
        verifyNoInteractions(problems);
    }

    @Test
    void shouldGiveTheTokenWhenTheAnswerCannotBeRecorded() {
        doThrow(new IllegalStateException("fixture")).when(problems).observeInstallation(11, false);

        assertThat(service().installationToken(11)).isEqualTo("ghs_test");
    }

    /** GitHub sends the event that ends a suspension once, so only one of several servers gets it. */
    @Test
    void shouldGetATokenAfterTheSuspensionWithoutTheEventThatEndsIt() {
        var suspended = new AtomicBoolean(true);
        var nanos = new AtomicLong();
        var tokens = suspendable(suspended, nanos::get);
        assertThatThrownBy(() -> tokens.installationToken(11)).isInstanceOf(InstallationSuspendedException.class);

        suspended.set(false);
        nanos.addAndGet(Duration.ofMinutes(1).toNanos());

        assertThat(tokens.installationToken(11)).isEqualTo("ghs_test");
    }

    @Test
    void shouldAskOnceWhenCallersRepeatDuringASuspension() {
        var nanos = new AtomicLong();
        var tokens = suspendable(new AtomicBoolean(true), nanos::get);

        for (int call = 0; call < 3; call++) {
            assertThatThrownBy(() -> tokens.installationToken(11))
                    .isInstanceOf(InstallationSuspendedException.class)
                    .hasCauseInstanceOf(WebClientResponseException.Forbidden.class);
            nanos.addAndGet(Duration.ofSeconds(29).toNanos());
        }

        assertThat(mints).hasValue(1);
        verify(problems).observeInstallation(11, false);
        verifyNoMoreInteractions(problems);
    }

    @Test
    void shouldKeepATokenLongerThanARefusal() {
        var suspended = new AtomicBoolean(true);
        var nanos = new AtomicLong();
        var tokens = suspendable(suspended, nanos::get);
        assertThatThrownBy(() -> tokens.installationToken(11)).isInstanceOf(InstallationSuspendedException.class);
        suspended.set(false);
        nanos.addAndGet(Duration.ofMinutes(1).toNanos());
        tokens.installationToken(11);

        nanos.addAndGet(Duration.ofMinutes(54).toNanos());

        assertThat(tokens.installationToken(11)).isEqualTo("ghs_test");
        assertThat(mints).as("one refusal and one token").hasValue(2);
    }

    @Test
    void shouldAskAtOnceWhenTheEventEndsTheSuspension() {
        var suspended = new AtomicBoolean(true);
        var tokens = suspendable(suspended, () -> 0);
        assertThatThrownBy(() -> tokens.installationToken(11)).isInstanceOf(InstallationSuspendedException.class);
        suspended.set(false);

        tokens.forget(11);

        assertThat(tokens.installationToken(11)).isEqualTo("ghs_test");
    }

    private GitHubAppTokenService suspendable(AtomicBoolean suspended, Ticker ticker) {
        return answering(suspended, () -> installation(suspended.get()), ticker);
    }

    private static ClientResponse installation(boolean suspended) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body("{\"id\":11,\"suspended_at\":" + (suspended ? "\"2026-12-01T00:00:00Z\"" : "null") + "}")
                .build();
    }

    private GitHubAppTokenService answering(
            AtomicBoolean refused, Supplier<ClientResponse> installation, Ticker ticker) {
        ExchangeFilterFunction github = (request, _) -> {
            if (HttpMethod.GET.equals(request.method())) return Mono.just(installation.get());
            mints.incrementAndGet();
            return Mono.just(
                    refused.get()
                            ? ClientResponse.create(HttpStatus.FORBIDDEN).build()
                            : token("ghs_test", Duration.ofHours(1)));
        };
        return new GitHubAppTokenService(GitHubAppCallsFixture.over(github, Clock.systemUTC()), problems, ticker);
    }

    @Test
    void shouldAskForANewTokenWhenGitHubSuspendedTheInstallation() {
        var tokens = service((_, _) -> Mono.just(token("ghs_" + mints.incrementAndGet(), Duration.ofHours(1))));
        String before = tokens.installationToken(11);

        tokens.forget(11);

        assertThat(tokens.installationToken(11)).isNotEqualTo(before);
    }

    /** Such an answer has the status of a success, so it says nothing about the access of the workspace. */
    @Test
    void shouldFailAsAnOutageWhenTheAnswerWithTheTokenBreaksOff() throws Exception {
        try (var github = new MockWebServer()) {
            github.start();
            github.enqueue(new MockResponse.Builder()
                    .code(201)
                    .setHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body("{\"token\":\"" + "a".repeat(100_000) + "\"}")
                    .onResponseBody(new SocketEffect.CloseSocket())
                    .build());
            var tokens = service((request, next) -> next.exchange(
                    ClientRequest.from(request).url(github.url("/token").uri()).build()));

            assertThatThrownBy(() -> tokens.installationToken(11))
                    .satisfies(failure ->
                            assertThat(TransientFailures.isTransient(failure)).isTrue());
        }
    }

    @Test
    void shouldAskGitHubToDeleteTheInstallation() {
        List<String> requests = new ArrayList<>();
        var tokens = service((request, _) -> {
            requests.add(request.method() + " " + request.url().getPath());
            return Mono.just(ClientResponse.create(HttpStatus.NO_CONTENT).build());
        });

        tokens.deleteInstallation(11);

        assertThat(requests).containsExactly("DELETE /app/installations/11");
    }
}

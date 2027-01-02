package de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.context.integrations.git.access.GitCredentialFixtures.granted;
import static de.tum.cit.aet.hephaestus.context.integrations.git.access.GitCredentialFixtures.sentToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitAccess;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitRefusal;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.netty.handler.timeout.ReadTimeoutException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

class GitHubGitCredentialsTest extends BaseUnitTest {

    private static final String CLONE_URL = "https://github.com/owner/repo.git";

    private final ConnectedWorkspaces credentials = new ConnectedWorkspaces();

    @Mock
    private GitHubAppTokenService appTokens;

    @Mock
    private ConnectionProblemRecorder problems;

    private final List<String> reads = new ArrayList<>();
    private HttpStatus answer = HttpStatus.OK;

    @Test
    void shouldGiveThePersonalTokenOnlyForACloneUrlOnItsServer() {
        credentials.connect(
                1L, new Row(gitHubToken(10L, "https://github.example.test"), new BearerToken("personal", null)));

        assertThat(sentToken(granted(source().find(1L, 10L, "https://github.example.test/owner/repo.git"))))
                .isEqualTo("personal");
        assertThat(source().find(1L, 10L, CLONE_URL)).isEqualTo(new GitAccess.None());
        assertThat(source().findForSync(1L, 10L, "https://github.example.test/owner%2frepo.git"))
                .isEqualTo(new GitAccess.None());
    }

    @Test
    void shouldGiveTheInstallationTokenOfTheConnection() {
        credentials.connect(1L, appConnection());
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.installationToken(77L)).thenReturn("installation");

        assertThat(sentToken(granted(source().find(1L, 10L, CLONE_URL)))).isEqualTo("installation");
    }

    @Test
    void shouldSignInWithNothingWhenTheServerHasNoAppConfigured() {
        credentials.connect(1L, appConnection());

        assertThat(sentToken(granted(source().find(1L, 10L, CLONE_URL)))).isNull();
    }

    @Test
    void shouldNameTheRefOfAReview() {
        assertThat(source().reviewHead(7)).isEqualTo("refs/pull/7/head");
    }

    static Stream<Named<Optional<Row>>> connectionsWithoutAccess() {
        return Stream.of(
                Named.of("no active connection", Optional.empty()),
                Named.of("no stored token", Optional.of(new Row(gitHubToken(10L, "https://github.com"), null))),
                Named.of(
                        "a blank token",
                        Optional.of(new Row(gitHubToken(10L, "https://github.com"), new BearerToken(" ", null)))),
                Named.of(
                        "another provider",
                        Optional.of(new Row(gitLab(10L, 41L, "https://github.com"), new BearerToken("glpat", null)))));
    }

    @ParameterizedTest
    @MethodSource("connectionsWithoutAccess")
    void shouldGiveNothingWhenTheWorkspaceHasNoAccess(Optional<Row> access) {
        access.ifPresent(row -> credentials.connect(1L, row));

        assertThat(source().find(1L, 10L, CLONE_URL)).isEqualTo(new GitAccess.None());
    }

    @Test
    void shouldGiveNothingWhenTheConnectionHasNoInstallation() {
        credentials.connect(1L, new Row(gitHubApp(10L, null), null));
        when(appTokens.isAppConfigured()).thenReturn(true);

        assertThat(source().find(1L, 10L, CLONE_URL)).isEqualTo(new GitAccess.None());
    }

    static Stream<RuntimeException> refusals() {
        return Stream.of(
                new InstallationSuspendedException(77L, new IllegalStateException("fixture")),
                new InstallationNotFoundException(77L, new IOException("404")),
                new UncheckedIOException(new IOException(
                        WebClientResponseException.create(401, "Unauthorized", new HttpHeaders(), new byte[0], null))));
    }

    @ParameterizedTest
    @MethodSource("refusals")
    void shouldGiveNothingWhenGitHubRefusesTheInstallationOrTheApp(RuntimeException refusal) {
        failToMint(refusal);

        assertThat(source().find(1L, 10L, CLONE_URL)).isEqualTo(new GitAccess.None());
    }

    @Test
    void shouldStopSyncBeforeAnotherMintWhenTheInstallationIsGoneDuringGitDiagnosis() {
        credentials.connect(1L, appConnection());
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.installationToken(77L)).thenReturn("installation");
        var missing = new InstallationNotFoundException(77L);
        when(appTokens.installationToken(eq(77L), any())).thenThrow(missing);
        var credential = granted(source().findForSync(1L, 10L, CLONE_URL));

        assertThatThrownBy(credential::afterRefusal).isSameAs(missing);
        verify(appTokens).installationToken(77L);
    }

    @Test
    void shouldStopOnlyTheSyncWhenTheInstallationGetsNoToken() {
        var refused = new InstallationSuspendedException(77L, new IllegalStateException("fixture"));
        failToMint(refused);

        assertThatThrownBy(() -> source().findForSync(1L, 10L, CLONE_URL)).isSameAs(refused);
        assertThat(source().find(1L, 10L, CLONE_URL)).isEqualTo(new GitAccess.None());
    }

    static Stream<RuntimeException> outages() {
        return Stream.of(
                new UncheckedIOException(new IOException("no answer", new SocketTimeoutException())),
                new UncheckedIOException(new IOException("cut off", ReadTimeoutException.INSTANCE)),
                new ProviderReply.ThrottleException(Instant.now().plusSeconds(60)));
    }

    /** "No access" would be false: the workspace still has it. */
    @ParameterizedTest
    @MethodSource("outages")
    void shouldSayThatGitHubGivesNoTokenNow(RuntimeException outage) {
        failToMint(outage);

        assertThat(source().find(1L, 10L, CLONE_URL)).isEqualTo(new GitAccess.Unavailable(outage));
    }

    /** A credential reaches log lines and error texts of the callers, so no text of it may show the token. */
    @Test
    void shouldShowTheTokenInNoTextOfTheCredential() {
        credentials.connect(1L, new Row(gitHubToken(10L, "https://github.com"), new BearerToken("personal", null)));

        var credential = granted(source().find(1L, 10L, CLONE_URL));

        assertThat(credential.toString()).doesNotContain("personal");
        assertThat(String.valueOf(credential.signIn())).doesNotContain("personal");
    }

    static Stream<Arguments> answersOfTheApi() {
        return Stream.of(
                Arguments.of(HttpStatus.OK, GitRefusal.Reason.GIT_PERMISSION),
                Arguments.of(HttpStatus.UNAUTHORIZED, GitRefusal.Reason.CREDENTIAL),
                Arguments.of(HttpStatus.FORBIDDEN, GitRefusal.Reason.REPOSITORY),
                Arguments.of(HttpStatus.NOT_FOUND, GitRefusal.Reason.REPOSITORY),
                Arguments.of(HttpStatus.TOO_MANY_REQUESTS, GitRefusal.Reason.UNKNOWN),
                Arguments.of(HttpStatus.NOT_IMPLEMENTED, GitRefusal.Reason.UNKNOWN));
    }

    @ParameterizedTest
    @MethodSource("answersOfTheApi")
    void shouldAskTheApiForTheRepositoryAfterGitWasRefused(HttpStatus answer, GitRefusal.Reason reason) {
        storedToken("personal");
        var credential = granted(source().find(1L, 10L, CLONE_URL));
        this.answer = answer;

        assertThat(credential.afterRefusal()).isEqualTo(reason);

        assertThat(reads).containsOnly("https://api.github.com/repos/owner/repo Bearer personal");
        if (reason == GitRefusal.Reason.CREDENTIAL) {
            verify(problems)
                    .observeCredential(
                            eq(1L),
                            eq(gitHubToken(10L, "https://github.com").fencingToken()),
                            any(Instant.class),
                            eq(true));
        }
        verifyNoMoreInteractions(problems);
    }

    @Test
    void shouldNotBlameATokenThatWasReplacedDuringTheFetch() {
        storedToken("old");
        var credential = granted(source().find(1L, 10L, CLONE_URL));
        storedToken("new");

        assertThat(credential.afterRefusal())
                .isInstanceOfSatisfying(
                        GitRefusal.Renewed.class,
                        renewed -> assertThat(sentToken(renewed.credential())).isEqualTo("new"));
        verifyNoInteractions(problems);
    }

    @Test
    void shouldMintTheTokenOfAnInstallationAgainWhenGitHubEndedIt() {
        var token = new AtomicReference<>("ended");
        credentials.connect(1L, appConnection());
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.installationToken(77L)).thenAnswer(call -> token.get());
        // The client asks with the time that its read has left.
        when(appTokens.installationToken(eq(77L), any())).thenAnswer(call -> token.get());
        doAnswer(call -> {
                    token.set("minted");
                    return null;
                })
                .when(appTokens)
                .dropToken(77L, "ended");
        var credential = granted(source().find(1L, 10L, CLONE_URL));
        answer = HttpStatus.UNAUTHORIZED;

        assertThat(credential.afterRefusal())
                .isInstanceOfSatisfying(
                        GitRefusal.Renewed.class,
                        renewed -> assertThat(sentToken(renewed.credential())).isEqualTo("minted"));
        verifyNoInteractions(problems);
    }

    @Test
    void shouldGiveNoReasonWhenTheConnectionEndedDuringTheFetch() {
        storedToken("personal");
        var credential = granted(source().find(1L, 10L, CLONE_URL));
        credentials.disconnect(1L);

        assertThat(credential.afterRefusal()).isEqualTo(GitRefusal.Reason.UNKNOWN);
        assertThat(reads).isEmpty();
    }

    @Test
    void shouldNotAskTheApiWithoutACredential() {
        credentials.connect(1L, appConnection());

        assertThat(granted(source().find(1L, 10L, CLONE_URL)).afterRefusal()).isEqualTo(GitRefusal.Reason.REPOSITORY);
        assertThat(reads).isEmpty();
    }

    private void storedToken(String token) {
        credentials.connect(1L, new Row(gitHubToken(10L, "https://github.com"), new BearerToken(token, null)));
    }

    private void failToMint(RuntimeException failure) {
        credentials.connect(1L, appConnection());
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.installationToken(77L)).thenThrow(failure);
    }

    private GitHubGitCredentials source() {
        var github = GitHubCallsFixture.over(
                (request, _) -> Mono.fromSupplier(() -> {
                    reads.add(request.url() + " " + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                    return ClientResponse.create(answer).build();
                }),
                credentials,
                appTokens,
                problems);
        return new GitHubGitCredentials(credentials, appTokens, github);
    }

    private static Row appConnection() {
        return new Row(gitHubApp(10L, 77L), null);
    }
}

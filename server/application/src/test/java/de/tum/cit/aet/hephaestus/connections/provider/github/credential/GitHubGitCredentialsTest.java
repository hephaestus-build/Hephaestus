package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures.granted;
import static de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures.sentToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.GitAccess;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.netty.handler.timeout.ReadTimeoutException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class GitHubGitCredentialsTest extends BaseUnitTest {

    private static final String CLONE_URL = "https://github.com/owner/repo.git";

    @Mock
    private SourceCredentials credentials;

    @Mock
    private GitHubInstallationTokens appTokens;

    @Test
    void shouldGiveThePersonalTokenOnlyForACloneUrlOnItsServer() {
        when(credentials.withToken(1L))
                .thenReturn(Optional.of(new SourceAccess(
                        gitHubToken(10L, "https://github.example.test"), new BearerToken("personal", null))));

        assertThat(sentToken(granted(source().find(1L, "https://github.example.test/owner/repo.git"))))
                .isEqualTo("personal");
        assertThat(source().find(1L, CLONE_URL)).isEqualTo(new GitAccess.None());
    }

    @Test
    void shouldGiveTheInstallationTokenOfTheConnection() {
        when(credentials.withToken(1L)).thenReturn(Optional.of(appConnection()));
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.installationToken(77L)).thenReturn("installation");

        assertThat(sentToken(granted(source().find(1L, CLONE_URL)))).isEqualTo("installation");
    }

    @Test
    void shouldSignInWithNothingWhenTheServerHasNoAppConfigured() {
        when(credentials.withToken(1L)).thenReturn(Optional.of(appConnection()));

        assertThat(sentToken(granted(source().find(1L, CLONE_URL)))).isNull();
    }

    @Test
    void shouldNameTheRefOfAReview() {
        assertThat(source().reviewHead(7)).isEqualTo("refs/pull/7/head");
    }

    static Stream<Named<Optional<SourceAccess>>> connectionsWithoutAccess() {
        return Stream.of(
                Named.of("no active connection", Optional.empty()),
                Named.of(
                        "no stored token", Optional.of(new SourceAccess(gitHubToken(10L, "https://github.com"), null))),
                Named.of(
                        "a blank token",
                        Optional.of(
                                new SourceAccess(gitHubToken(10L, "https://github.com"), new BearerToken(" ", null)))),
                Named.of(
                        "another provider",
                        Optional.of(new SourceAccess(
                                gitLab(10L, 41L, "https://github.com"), new BearerToken("glpat", null)))));
    }

    @ParameterizedTest
    @MethodSource("connectionsWithoutAccess")
    void shouldGiveNothingWhenTheWorkspaceHasNoAccess(Optional<SourceAccess> access) {
        when(credentials.withToken(1L)).thenReturn(access);

        assertThat(source().find(1L, CLONE_URL)).isEqualTo(new GitAccess.None());
    }

    @Test
    void shouldGiveNothingWhenTheConnectionHasNoInstallation() {
        when(credentials.withToken(1L)).thenReturn(Optional.of(new SourceAccess(gitHubApp(10L, null), null)));
        when(appTokens.isAppConfigured()).thenReturn(true);

        assertThat(source().find(1L, CLONE_URL)).isEqualTo(new GitAccess.None());
    }

    static Stream<RuntimeException> refusals() {
        return Stream.of(
                new InstallationSuspendedException(77L),
                new InstallationNotFoundException(77L, new IOException("404")),
                new UncheckedIOException(new IOException(
                        WebClientResponseException.create(401, "Unauthorized", new HttpHeaders(), new byte[0], null))));
    }

    @ParameterizedTest
    @MethodSource("refusals")
    void shouldGiveNothingWhenGitHubRefusesTheInstallationOrTheApp(RuntimeException refusal) {
        failToMint(refusal);

        assertThat(source().find(1L, CLONE_URL)).isEqualTo(new GitAccess.None());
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

        assertThat(source().find(1L, CLONE_URL)).isEqualTo(new GitAccess.Unavailable(outage));
    }

    /** A credential reaches log lines and error texts of the callers, so no text of it may show the token. */
    @Test
    void shouldShowTheTokenInNoTextOfTheCredential() {
        when(credentials.withToken(1L))
                .thenReturn(Optional.of(
                        new SourceAccess(gitHubToken(10L, "https://github.com"), new BearerToken("personal", null))));

        var credential = granted(source().find(1L, CLONE_URL));

        assertThat(credential.toString()).doesNotContain("personal");
        assertThat(String.valueOf(credential.signIn())).doesNotContain("personal");
    }

    private void failToMint(RuntimeException failure) {
        when(credentials.withToken(1L)).thenReturn(Optional.of(appConnection()));
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.installationToken(77L)).thenThrow(failure);
    }

    private GitHubGitCredentials source() {
        return new GitHubGitCredentials(credentials, appTokens);
    }

    private static SourceAccess appConnection() {
        return new SourceAccess(gitHubApp(10L, 77L), null);
    }
}

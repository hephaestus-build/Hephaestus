package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmTokenUnavailableException;
import io.netty.handler.timeout.ReadTimeoutException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class GitHubScmTokenSourceTest extends BaseUnitTest {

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

        assertThat(source().accessToken(1L, "https://github.example.test/owner/repo.git"))
                .contains("personal");
        assertThat(source().accessToken(1L, CLONE_URL)).isEmpty();
    }

    @Test
    void shouldGiveTheInstallationTokenOfTheConnection() {
        when(credentials.withToken(1L)).thenReturn(Optional.of(appConnection()));
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.installationToken(77L)).thenReturn("installation");

        assertThat(source().accessToken(1L, CLONE_URL)).contains("installation");
    }

    @Test
    void shouldGiveNoTokenWhenTheServerHasNoAppConfigured() {
        when(credentials.withToken(1L)).thenReturn(Optional.of(appConnection()));

        assertThat(source().accessToken(1L, CLONE_URL)).isEmpty();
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
    void shouldGiveNoTokenWhenGitHubRefusesTheInstallationOrTheApp(RuntimeException refusal) {
        failToMint(refusal);

        assertThat(source().accessToken(1L, CLONE_URL)).isEmpty();
    }

    static Stream<RuntimeException> outages() {
        return Stream.of(
                new UncheckedIOException(new IOException("no answer", new SocketTimeoutException())),
                new UncheckedIOException(new IOException("cut off", ReadTimeoutException.INSTANCE)),
                new ProviderReply.ThrottleException(Instant.now().plusSeconds(60)));
    }

    /** An empty answer would say that the workspace has no access. */
    @ParameterizedTest
    @MethodSource("outages")
    void shouldFailAsAnOutageWhenGitHubGivesNoTokenNow(RuntimeException outage) {
        failToMint(outage);

        assertThatThrownBy(() -> source().accessToken(1L, CLONE_URL))
                .isInstanceOf(ScmTokenUnavailableException.class)
                .hasCause(outage)
                .satisfies(failure ->
                        assertThat(TransientFailures.isTransient(failure)).isTrue());
    }

    private void failToMint(RuntimeException failure) {
        when(credentials.withToken(1L)).thenReturn(Optional.of(appConnection()));
        when(appTokens.isAppConfigured()).thenReturn(true);
        when(appTokens.installationToken(77L)).thenThrow(failure);
    }

    private GitHubScmTokenSource source() {
        return new GitHubScmTokenSource(mock(SourceConnections.class), new GitHubGitAccess(credentials, appTokens));
    }

    private static SourceAccess appConnection() {
        return new SourceAccess(gitHubApp(10L, 77L), null);
    }
}

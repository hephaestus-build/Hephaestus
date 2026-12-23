package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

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

    private GitHubScmTokenSource source() {
        return new GitHubScmTokenSource(mock(SourceConnections.class), new GitHubGitAccess(credentials, appTokens));
    }

    private static SourceAccess appConnection() {
        return new SourceAccess(gitHubApp(10L, 77L), null);
    }
}

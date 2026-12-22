package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveScm;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveScmCredentials;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.AuthMode;
import de.tum.cit.aet.hephaestus.connections.spi.InstallationTokenProvider.ScmConnection;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitHubScmTokenSourceTest extends BaseUnitTest {

    private static final String CLONE_URL = "https://github.com/owner/repo.git";

    @Mock
    private ActiveScmCredentials credentials;

    @Mock
    private GitHubAppTokenService appTokens;

    @Test
    void shouldGiveThePersonalTokenOnlyForACloneUrlOnItsServer() {
        when(credentials.withToken(1L))
                .thenReturn(Optional.of(new ActiveScm(
                        10L,
                        1L,
                        IntegrationKind.GITHUB,
                        new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, "https://github.example.test"),
                        new BearerToken("personal", null))));

        assertThat(source().accessToken(1L, "https://github.example.test/owner/repo.git"))
                .contains("personal");
        assertThat(source().accessToken(1L, CLONE_URL)).isEmpty();
    }

    @Test
    void shouldGiveTheInstallationTokenOfTheConnection() {
        when(credentials.withToken(1L)).thenReturn(Optional.of(appConnection()));
        when(appTokens.isConfigured()).thenReturn(true);
        when(appTokens.getInstallationToken(77L)).thenReturn("installation");

        assertThat(source().accessToken(1L, CLONE_URL)).contains("installation");
    }

    @Test
    void shouldGiveNoTokenWhenTheServerHasNoAppConfigured() {
        when(credentials.withToken(1L)).thenReturn(Optional.of(appConnection()));

        assertThat(source().accessToken(1L, CLONE_URL)).isEmpty();
    }

    private GitHubScmTokenSource source() {
        return new GitHubScmTokenSource(
                mock(ConnectionService.class), new GitHubWorkspaceAccess(credentials, appTokens));
    }

    private static ActiveScm appConnection() {
        return new ActiveScm(
                10L, 1L, IntegrationKind.GITHUB, new ScmConnection(AuthMode.INSTALLATION_APP, 77L, null), null);
    }
}

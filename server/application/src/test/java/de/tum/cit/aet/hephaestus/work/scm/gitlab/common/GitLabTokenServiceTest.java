package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService.ServerAccess;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitLabTokenServiceTest extends BaseUnitTest {

    private static final String SERVER = "https://gitlab.example.com";

    @Mock
    private SourceCredentials credentials;

    private GitLabTokenService tokenService;

    @BeforeEach
    void setUp() {
        tokenService = new GitLabTokenService(credentials);
    }

    @Test
    void shouldReadTheServerAndTheTokenOnce() {
        when(credentials.withToken(1L)).thenReturn(connection(SERVER, "glpat-test-token"));

        assertThat(tokenService.access(1L)).isEqualTo(new ServerAccess(SERVER, "glpat-test-token"));
        verify(credentials).withToken(1L);
        verifyNoMoreInteractions(credentials);
    }

    @Test
    void shouldStripTheTrailingSlashOfTheStoredServer() {
        when(credentials.withToken(1L)).thenReturn(connection(SERVER + "/", "glpat-test-token"));

        assertThat(tokenService.access(1L).serverUrl()).isEqualTo(SERVER);
    }

    @Test
    void shouldReadTheServerAndTheTokenOfTheNewConnectionAfterAReplacement() {
        when(credentials.withToken(1L))
                .thenReturn(connection(SERVER, "first"))
                .thenReturn(connection("https://gitlab.moved.test", "second"));

        assertThat(tokenService.access(1L)).isEqualTo(new ServerAccess(SERVER, "first"));
        assertThat(tokenService.access(1L)).isEqualTo(new ServerAccess("https://gitlab.moved.test", "second"));
    }

    @Test
    void shouldRefuseAScopeThatMayNotCallTheProvider() {
        when(credentials.withToken(1L)).thenReturn(Optional.empty());

        assertRefused("no active GitLab connection");
    }

    @Test
    void shouldRefuseAGitHubConnection() {
        when(credentials.withToken(1L))
                .thenReturn(Optional.of(new SourceAccess(
                        gitHubToken(5L, "https://github.com"), new BearerToken("ghp-test-token", null))));

        assertRefused("no active GitLab connection");
    }

    @Test
    void shouldRefuseAConnectionWithoutAToken() {
        when(credentials.withToken(1L)).thenReturn(Optional.of(new SourceAccess(gitLab(5L, 41L, SERVER), null)));
        assertRefused("no stored token");

        when(credentials.withToken(1L)).thenReturn(connection(SERVER, "  "));
        assertRefused("no stored token");
    }

    @Test
    void shouldNotPrintTheToken() {
        assertThat(new ServerAccess(SERVER, "glpat-test-token"))
                .asString()
                .contains(SERVER)
                .doesNotContain("glpat-test-token");
    }

    private void assertRefused(String reason) {
        assertThatThrownBy(() -> tokenService.access(1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(reason);
    }

    private static Optional<SourceAccess> connection(String serverUrl, String token) {
        return Optional.of(new SourceAccess(gitLab(5L, 41L, serverUrl), new BearerToken(token, null)));
    }
}

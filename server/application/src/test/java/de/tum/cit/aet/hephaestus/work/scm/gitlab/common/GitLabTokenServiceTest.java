package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.Mock;

@Tag("unit")
class GitLabTokenServiceTest extends BaseUnitTest {

    private static final String SERVER = "https://gitlab.example.com";

    @Mock(answer = Answers.CALLS_REAL_METHODS)
    private SourceConnections sources;

    @Mock
    private SourceCredentials credentials;

    private GitLabTokenService tokenService;

    @BeforeEach
    void setUp() {
        GitLabProperties properties = new GitLabProperties(
                "https://gitlab.com", Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofMillis(200));

        tokenService = new GitLabTokenService(sources, credentials, properties);
    }

    @Nested
    class GetAccessToken {

        @Test
        void shouldReturnTokenForActiveScope() {
            when(credentials.withToken(1L)).thenReturn(access("glpat-test-token"));

            assertThat(tokenService.getAccessToken(1L)).isEqualTo("glpat-test-token");
        }

        @Test
        void shouldReadTheCurrentTokenAfterReplacement() {
            when(credentials.withToken(1L)).thenReturn(access("first")).thenReturn(access("second"));

            assertThat(tokenService.getAccessToken(1L)).isEqualTo("first");
            assertThat(tokenService.getAccessToken(1L)).isEqualTo("second");
        }

        @Test
        void shouldThrowForAScopeThatMayNotCallTheProvider() {
            when(credentials.withToken(1L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> tokenService.getAccessToken(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("not active");
        }

        @Test
        void shouldNotHandOutTheTokenOfAGitHubConnection() {
            when(credentials.withToken(1L))
                    .thenReturn(Optional.of(new SourceAccess(
                            gitHubToken(5L, "https://github.com"), new BearerToken("ghp-test-token", null))));

            assertThatThrownBy(() -> tokenService.getAccessToken(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no active GitLab connection");
        }

        @Test
        void shouldThrowWhenNoTokenStored() {
            when(credentials.withToken(1L)).thenReturn(Optional.of(new SourceAccess(source(SERVER), null)));

            assertThatThrownBy(() -> tokenService.getAccessToken(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no token is stored");
        }

        @Test
        void shouldThrowWhenTokenIsBlank() {
            when(credentials.withToken(1L)).thenReturn(access("  "));

            assertThatThrownBy(() -> tokenService.getAccessToken(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no token is stored");
        }
    }

    @Nested
    class ResolveServerUrl {

        @Test
        void shouldReturnCustomUrl() {
            when(sources.findActive(1L)).thenReturn(Optional.of(source(SERVER)));

            assertThat(tokenService.resolveServerUrl(1L)).isEqualTo(SERVER);
        }

        @Test
        void shouldStripTrailingSlash() {
            when(sources.findActive(1L)).thenReturn(Optional.of(source(SERVER + "/")));

            assertThat(tokenService.resolveServerUrl(1L)).isEqualTo(SERVER);
        }

        @Test
        void shouldReturnDefaultUrlWithoutAConnection() {
            when(sources.findActive(1L)).thenReturn(Optional.empty());

            assertThat(tokenService.resolveServerUrl(1L)).isEqualTo("https://gitlab.com");
        }

        @Test
        void shouldNotReturnTheServerOfAGitHubConnection() {
            when(sources.findActive(1L)).thenReturn(Optional.of(gitHubToken(5L, "https://github.com")));

            assertThat(tokenService.resolveServerUrl(1L)).isEqualTo("https://gitlab.com");
        }
    }

    private static SourceConnection source(String serverUrl) {
        return gitLab(5L, 41L, serverUrl);
    }

    private static Optional<SourceAccess> access(String token) {
        return Optional.of(new SourceAccess(source(SERVER), new BearerToken(token, null)));
    }
}

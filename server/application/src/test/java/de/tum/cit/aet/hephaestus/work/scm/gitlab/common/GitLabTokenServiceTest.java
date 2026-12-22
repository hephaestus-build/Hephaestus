package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider.ScmAccess;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider.ScmConnection;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

@Tag("unit")
class GitLabTokenServiceTest extends BaseUnitTest {

    @Mock
    private InstallationTokenProvider tokenProvider;

    private GitLabTokenService tokenService;

    @BeforeEach
    void setUp() {
        GitLabProperties properties = new GitLabProperties(
                "https://gitlab.com", Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofMillis(200));

        tokenService = new GitLabTokenService(tokenProvider, properties);
    }

    @Nested
    class GetAccessToken {

        @Test
        void shouldReturnTokenForActiveScope() {
            when(tokenProvider.access(1L, IntegrationKind.GITLAB))
                    .thenReturn(new ScmAccess(
                            true, new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null), "glpat-test-token"));

            String token = tokenService.getAccessToken(1L);

            assertThat(token).isEqualTo("glpat-test-token");
        }

        @Test
        void shouldReadTheCurrentTokenAfterReplacement() {
            var connection = new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null);
            when(tokenProvider.access(1L, IntegrationKind.GITLAB))
                    .thenReturn(new ScmAccess(true, connection, "first"), new ScmAccess(true, connection, "second"));

            assertThat(tokenService.getAccessToken(1L)).isEqualTo("first");
            assertThat(tokenService.getAccessToken(1L)).isEqualTo("second");
        }

        @Test
        void shouldThrowForInactiveScope() {
            when(tokenProvider.access(1L, IntegrationKind.GITLAB))
                    .thenReturn(
                            new ScmAccess(false, new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null), null));

            assertThatThrownBy(() -> tokenService.getAccessToken(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("not active");
        }

        @Test
        void shouldThrowWhenNoTokenStored() {
            when(tokenProvider.access(1L, IntegrationKind.GITLAB))
                    .thenReturn(
                            new ScmAccess(true, new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null), null));

            assertThatThrownBy(() -> tokenService.getAccessToken(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no token is stored");
        }

        @Test
        void shouldThrowWhenTokenIsBlank() {
            when(tokenProvider.access(1L, IntegrationKind.GITLAB))
                    .thenReturn(
                            new ScmAccess(true, new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null), "  "));

            assertThatThrownBy(() -> tokenService.getAccessToken(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no token is stored");
        }
    }

    @Nested
    class ResolveServerUrl {

        @Test
        void shouldReturnCustomUrl() {
            when(tokenProvider.connection(1L, IntegrationKind.GITLAB))
                    .thenReturn(new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, "https://gitlab.example.com"));

            assertThat(tokenService.resolveServerUrl(1L)).isEqualTo("https://gitlab.example.com");
        }

        @Test
        void shouldStripTrailingSlash() {
            when(tokenProvider.connection(1L, IntegrationKind.GITLAB))
                    .thenReturn(new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, "https://gitlab.example.com/"));

            assertThat(tokenService.resolveServerUrl(1L)).isEqualTo("https://gitlab.example.com");
        }

        @Test
        void shouldReturnDefaultUrl() {
            when(tokenProvider.connection(1L, IntegrationKind.GITLAB))
                    .thenReturn(new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null));

            assertThat(tokenService.resolveServerUrl(1L)).isEqualTo("https://gitlab.com");
        }
    }
}

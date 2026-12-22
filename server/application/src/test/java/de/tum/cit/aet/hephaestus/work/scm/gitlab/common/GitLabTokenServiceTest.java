package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveScm;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveScmCredentials;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.AuthMode;
import de.tum.cit.aet.hephaestus.connections.spi.InstallationTokenProvider;
import de.tum.cit.aet.hephaestus.connections.spi.InstallationTokenProvider.ScmAccess;
import de.tum.cit.aet.hephaestus.connections.spi.InstallationTokenProvider.ScmConnection;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import java.time.Duration;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClient.RequestHeadersSpec;
import org.springframework.web.reactive.function.client.WebClient.RequestHeadersUriSpec;
import org.springframework.web.reactive.function.client.WebClient.ResponseSpec;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabTokenServiceTest extends BaseUnitTest {

    @Mock
    private InstallationTokenProvider tokenProvider;

    @Mock
    private ActiveScmCredentials credentials;

    private WebClient mockWebClient;
    private GitLabTokenService tokenService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        // Build a real WebClient.Builder that returns our mock WebClient
        mockWebClient = mock(WebClient.class);
        WebClient.Builder builder = mock(WebClient.Builder.class);
        when(builder.build()).thenReturn(mockWebClient);

        GitLabProperties properties = new GitLabProperties(
                "https://gitlab.com",
                Duration.ofSeconds(30),
                Duration.ofSeconds(60),
                Duration.ofMillis(200),
                Duration.ofMinutes(5));

        tokenService = new GitLabTokenService(tokenProvider, credentials, () -> builder, properties);
    }

    @Nested
    class Access {

        @Test
        void shouldReturnTheServerAndTokenOfTheConnection() {
            when(credentials.withToken(1L))
                    .thenReturn(Optional.of(source(IntegrationKind.GITLAB, "https://gitlab.example.com/", "glpat")));

            assertThat(tokenService.access(1L))
                    .isEqualTo(new GitLabTokenService.ServerAccess("https://gitlab.example.com", "glpat"));
            verifyNoInteractions(tokenProvider);
        }

        @Test
        void shouldRefuseTheTokenOfAnotherProvider() {
            when(credentials.withToken(1L))
                    .thenReturn(Optional.of(source(IntegrationKind.GITHUB, "https://github.com", "ghp")));

            assertThatThrownBy(() -> tokenService.access(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no active GitLab connection");
        }

        @Test
        void shouldRefuseWhenNoTokenIsStored() {
            when(credentials.withToken(1L))
                    .thenReturn(Optional.of(source(IntegrationKind.GITLAB, "https://gitlab.example.com", null)));

            assertThatThrownBy(() -> tokenService.access(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no stored token");
        }

        private static ActiveScm source(IntegrationKind kind, String serverUrl, @Nullable String token) {
            return new ActiveScm(
                    10L,
                    1L,
                    kind,
                    new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, serverUrl),
                    token == null ? null : new BearerToken(token, null));
        }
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

    @Nested
    class ValidateToken {

        @Test
        void shouldReturnNullWhenTokenRetrievalFails() {
            when(tokenProvider.access(1L, IntegrationKind.GITLAB))
                    .thenReturn(
                            new ScmAccess(false, new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null), null));

            assertThat(tokenService.validateToken(1L)).isNull();
        }

        @Test
        @SuppressWarnings("unchecked")
        void shouldUseCacheForRepeatedValidation() {
            when(tokenProvider.access(1L, IntegrationKind.GITLAB))
                    .thenReturn(new ScmAccess(
                            true, new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null), "glpat-test"));
            when(tokenProvider.connection(1L, IntegrationKind.GITLAB))
                    .thenReturn(new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null));

            // Set up WebClient mock chain
            RequestHeadersUriSpec<?> uriSpec = mock(RequestHeadersUriSpec.class);
            RequestHeadersSpec<?> headersSpec = mock(RequestHeadersSpec.class);
            ResponseSpec responseSpec = mock(ResponseSpec.class);

            when(mockWebClient.get()).thenReturn((RequestHeadersUriSpec) uriSpec);
            when(uriSpec.uri(anyString())).thenReturn((RequestHeadersSpec) headersSpec);
            when(headersSpec.header(anyString(), anyString())).thenReturn((RequestHeadersSpec) headersSpec);
            lenient().doReturn(headersSpec).when(headersSpec).attribute(anyString(), any());
            when(headersSpec.retrieve()).thenReturn(responseSpec);
            when(responseSpec.bodyToMono(eq(GitLabTokenService.GitLabUserResponse.class)))
                    .thenReturn(Mono.just(new GitLabTokenService.GitLabUserResponse(42L, "testuser")));

            // First call → makes HTTP request
            GitLabTokenService.ValidatedToken result1 = tokenService.validateToken(1L);
            assertThat(result1).isNotNull();
            assertThat(result1.username()).isEqualTo("testuser");
            assertThat(result1.gitlabUserId()).isEqualTo(42L);

            // Second call → cached (WebClient not called again)
            GitLabTokenService.ValidatedToken result2 = tokenService.validateToken(1L);
            assertThat(result2).isSameAs(result1);
        }
    }

    @Nested
    class IsTokenValid {

        @Test
        void shouldReturnFalseWhenInactive() {
            when(tokenProvider.access(1L, IntegrationKind.GITLAB))
                    .thenReturn(
                            new ScmAccess(false, new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null), null));

            assertThat(tokenService.isTokenValid(1L)).isFalse();
        }
    }

    @Nested
    class InvalidateCache {

        @Test
        void shouldInvalidateCachedValidation() {
            // Just verify no exception — cache invalidation is fire-and-forget
            tokenService.invalidateCache(1L);
            tokenService.invalidateCache(999L);
        }
    }
}

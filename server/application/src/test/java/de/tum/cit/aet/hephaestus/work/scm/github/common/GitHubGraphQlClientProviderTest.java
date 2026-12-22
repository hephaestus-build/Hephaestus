package de.tum.cit.aet.hephaestus.work.scm.github.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ActiveScm;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider.ScmConnection;
import de.tum.cit.aet.hephaestus.connections.api.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.connections.egress.SilentModeGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.connections.egress.SilentModeGraphQlInterceptor;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.work.scm.github.credentials.GitHubCredentialRefusalFilter;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHRateLimit;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class GitHubGraphQlClientProviderTest extends BaseUnitTest {

    @Mock
    private HttpGraphQlClient baseClient;

    @Mock
    private InstallationTokenProvider tokenProvider;

    @Mock
    private GitHubAppTokenService appTokens;

    @Mock
    private CircuitBreaker circuitBreaker;

    @Mock
    private RateLimitTracker rateLimitTracker;

    @Mock
    private GitHubRestRateLimitSeeder rateLimitSeeder;

    @Mock
    private SilentModeGraphQlClientFactory clientFactory;

    private GitHubGraphQlClientProvider provider;

    @BeforeEach
    void setUp() {
        provider = new GitHubGraphQlClientProvider(
                baseClient, tokenProvider, appTokens, circuitBreaker, rateLimitTracker, rateLimitSeeder, clientFactory);
    }

    @Test
    void shouldRefuseACredentialFromTheOtherProviderBeforeBuildingAClient() {
        var credential = new ActiveScm(
                new ConnectionGrant(1L, IntegrationKind.GITLAB, 0L, 0L),
                new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, "https://other.example.test"),
                new BearerToken("synthetic-token", null));

        assertThatThrownBy(() -> provider.forRestoreRead(credential)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> provider.forCredential(42L, credential, new ProviderReply.Exchange()))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(clientFactory);
    }

    @Test
    void shouldRefuseAnAppWithoutAnInstallationIdBeforeMintingAToken() {
        var app = new ActiveScm(
                new ConnectionGrant(1L, IntegrationKind.GITHUB, 0L, 0L),
                new ScmConnection(AuthMode.INSTALLATION_APP, null, "https://github.com"),
                null);

        assertThatThrownBy(() -> provider.forRestoreRead(app)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(appTokens, clientFactory);
    }

    @Test
    void shouldBuildNoClientForAScopeThatIsConnectedToAnotherTool() {
        when(tokenProvider.access(42L, IntegrationKind.GITHUB))
                .thenReturn(new InstallationTokenProvider.ScmAccess(true, ScmConnection.NONE, null));

        assertThatThrownBy(() -> provider.forScope(42L)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(clientFactory, appTokens);
    }

    @Test
    void shouldReturnGuardedClientWhenPersonalAccessTokenScopeIsActive() {
        when(tokenProvider.access(42L, IntegrationKind.GITHUB))
                .thenReturn(new InstallationTokenProvider.ScmAccess(
                        true, new ScmConnection(AuthMode.PERSONAL_ACCESS_TOKEN, null, null), "github-token"));
        HttpGraphQlClient guardedClient = mock(HttpGraphQlClient.class);
        when(clientFactory.withBearerTokenAndAttribute(
                        baseClient, "github-token", GitHubCredentialRefusalFilter.SCOPE_ID_ATTRIBUTE, 42L))
                .thenReturn(guardedClient);

        assertThat(provider.forScope(42L)).isSameAs(guardedClient);
    }

    @Test
    void shouldSendTheCapturedTokenOnlyToTheNativeGitHubEndpointWithoutResolvingTheScopeAgain() {
        String token = "synthetic-token-read-with-the-connection";
        List<ClientRequest> sent = new CopyOnWriteArrayList<>();
        WebClient transport = WebClient.builder()
                .baseUrl("https://api.github.com/graphql")
                .exchangeFunction(request -> {
                    sent.add(request);
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body("{\"data\":{\"probe\":true}}")
                            .build());
                })
                .build();
        var factory =
                new SilentModeGraphQlClientFactory(new SilentModeGraphQlInterceptor(mock(OutboundEgressGuard.class)));
        var bound = new GitHubGraphQlClientProvider(
                factory.create(transport, name -> Mono.just("query Probe { probe }")),
                tokenProvider,
                appTokens,
                circuitBreaker,
                rateLimitTracker,
                rateLimitSeeder,
                factory);

        bound.withToken(token).documentName("Probe").execute().block();

        assertThat(sent).singleElement().satisfies(request -> {
            assertThat(request.url()).isEqualTo(URI.create("https://api.github.com/graphql"));
            assertThat(request.headers().get(HttpHeaders.AUTHORIZATION)).containsExactly("Bearer " + token);
        });
        verifyNoInteractions(tokenProvider, appTokens, rateLimitSeeder);
    }

    @Nested
    class RateLimitDelegation {

        @Test
        void trackRateLimitDelegates() {
            ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
            GHRateLimit rateLimit = new GHRateLimit();
            when(rateLimitTracker.updateFromResponse(eq(42L), eq(response))).thenReturn(rateLimit);

            GHRateLimit result = provider.trackRateLimit(42L, response);

            assertThat(result).isSameAs(rateLimit);
            verify(rateLimitTracker).updateFromResponse(42L, response);
        }

        @Test
        void isRateLimitCriticalDelegates() {
            when(rateLimitTracker.isCritical(42L)).thenReturn(true);

            assertThat(provider.isRateLimitCritical(42L)).isTrue();
            verify(rateLimitTracker).isCritical(42L);
        }

        @Test
        void waitIfRateLimitLowDelegates() throws InterruptedException {
            when(rateLimitTracker.waitIfNeeded(42L)).thenReturn(true);

            boolean result = provider.waitIfRateLimitLow(42L);

            assertThat(result).isTrue();
            verify(rateLimitTracker).waitIfNeeded(42L);
        }

        @Test
        void getRateLimitRemainingDelegates() {
            when(rateLimitTracker.getRemaining(42L)).thenReturn(500);

            assertThat(provider.getRateLimitRemaining(42L)).isEqualTo(500);
            verify(rateLimitTracker).getRemaining(42L);
        }

        @Test
        void getRateLimitResetAtDelegates() {
            Instant resetAt = Instant.parse("2026-01-15T10:30:00Z");
            when(rateLimitTracker.getResetAt(42L)).thenReturn(resetAt);

            assertThat(provider.getRateLimitResetAt(42L)).isEqualTo(resetAt);
            verify(rateLimitTracker).getResetAt(42L);
        }

        @Test
        void getRateLimitTrackerReturnsInstance() {
            assertThat(provider.getRateLimitTracker()).isSameAs(rateLimitTracker);
        }
    }

    @Nested
    class CircuitBreakerTests {

        @Test
        void isCircuitClosedWhenClosed() {
            when(circuitBreaker.getState()).thenReturn(CircuitBreaker.State.CLOSED);

            assertThat(provider.isCircuitClosed()).isTrue();
        }
    }
}

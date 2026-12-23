package de.tum.cit.aet.hephaestus.work.scm.github.common;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlThrottle;
import de.tum.cit.aet.hephaestus.work.scm.github.credentials.GitHubCredentialRefusalFilter;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHRateLimit;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
    private SourceCredentials credentials;

    @Mock
    private GitHubInstallationTokens installationTokens;

    @Mock
    private RateLimitTracker rateLimitTracker;

    @Mock
    private GitHubRestRateLimitSeeder rateLimitSeeder;

    @Mock
    private ProviderGraphQlClientFactory clientFactory;

    private GitHubGraphQlClientProvider provider;

    @BeforeEach
    void setUp() {
        provider = new GitHubGraphQlClientProvider(
                baseClient, credentials, installationTokens, rateLimitTracker, rateLimitSeeder, clientFactory);
    }

    @Test
    void shouldRefuseACredentialFromTheOtherProviderBeforeBuildingAClient() {
        var credential = new SourceAccess(
                gitLab(1L, 41L, "https://other.example.test"), new BearerToken("synthetic-token", null));
        when(credentials.withToken(42L)).thenReturn(Optional.of(credential));

        assertThatThrownBy(() -> provider.forRestoreRead(credential)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> provider.forCredential(42L, credential, new ProviderReply.Exchange()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> provider.forScope(42L)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(clientFactory, installationTokens);
    }

    @Test
    void shouldRefuseAnAppWithoutAnInstallationIdBeforeMintingAToken() {
        var app = new SourceAccess(gitHubApp(1L, null), null);

        assertThatThrownBy(() -> provider.forRestoreRead(app)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(installationTokens, clientFactory);
    }

    @Test
    void shouldReturnGuardedClientWhenPersonalAccessTokenScopeIsActive() {
        when(credentials.withToken(42L))
                .thenReturn(Optional.of(new SourceAccess(
                        gitHubToken(1L, "https://github.com"), new BearerToken("github-token", null))));
        HttpGraphQlClient guardedClient = mock(HttpGraphQlClient.class);
        when(clientFactory.withBearerTokenAndAttribute(
                        baseClient, "github-token", GitHubCredentialRefusalFilter.SCOPE_ID_ATTRIBUTE, 42L))
                .thenReturn(guardedClient);

        assertThat(provider.forScope(42L)).isSameAs(guardedClient);
    }

    @Test
    void shouldUseATokenOfTheInstallationOfTheConnection() {
        when(credentials.withToken(42L)).thenReturn(Optional.of(new SourceAccess(gitHubApp(1L, 7L), null)));
        when(installationTokens.installationToken(7L)).thenReturn("installation-token");
        HttpGraphQlClient withToken = mock(HttpGraphQlClient.class);
        HttpGraphQlClient guardedClient = mock(HttpGraphQlClient.class);
        when(clientFactory.withBearerTokenAndAttribute(
                        baseClient, "installation-token", GitHubCredentialRefusalFilter.SCOPE_ID_ATTRIBUTE, 42L))
                .thenReturn(withToken);
        when(clientFactory.withAttribute(withToken, ProviderGraphQlThrottle.INSTALLATION_ATTRIBUTE, 7L))
                .thenReturn(guardedClient);

        assertThat(provider.forScope(42L)).isSameAs(guardedClient);
    }

    @Test
    void shouldRefuseAScopeThatMayNotCallTheProvider() {
        when(credentials.withToken(42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> provider.forScope(42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not active");
        verifyNoInteractions(installationTokens, clientFactory);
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
        var factory = new ProviderGraphQlClientFactory();
        var bound = new GitHubGraphQlClientProvider(
                factory.create(transport, name -> Mono.just("query Probe { probe }")),
                credentials,
                installationTokens,
                rateLimitTracker,
                rateLimitSeeder,
                factory);

        bound.withToken(token).documentName("Probe").execute().block();

        assertThat(sent).singleElement().satisfies(request -> {
            assertThat(request.url()).isEqualTo(URI.create("https://api.github.com/graphql"));
            assertThat(request.headers().get(HttpHeaders.AUTHORIZATION)).containsExactly("Bearer " + token);
        });
        verifyNoInteractions(credentials, installationTokens, rateLimitSeeder);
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
}

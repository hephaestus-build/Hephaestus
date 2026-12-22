package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures.gitHubToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.api.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.credentials.GitLabCredentialHealthFilter;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabGraphQlClientProviderTest extends BaseUnitTest {

    @Mock
    private HttpGraphQlClient baseClient;

    @Mock
    private GitLabTokenService tokenService;

    @Mock
    private GitLabRateLimitTracker rateLimitTracker;

    @Mock
    private ProviderGraphQlClientFactory clientFactory;

    private GitLabGraphQlClientProvider provider;

    @BeforeEach
    void setUp() {
        provider = new GitLabGraphQlClientProvider(
                baseClient, tokenService, rateLimitTracker, clientFactory, mock(GitLabCredentialHealthFilter.class));
    }

    @Test
    void shouldRefuseACredentialFromTheOtherProviderBeforeBuildingAClient() {
        var credential = new SourceAccess(
                gitHubToken(1L, "https://other.example.test"), new BearerToken("synthetic-token", null));

        assertThatThrownBy(() -> provider.forRestoreRead(credential)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> provider.forCredential(42L, credential, new ProviderReply.Exchange()))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(clientFactory);
    }

    @Nested
    class ForScope {

        @Test
        void shouldBuildClientWithCorrectUrlAndAuth() {
            when(tokenService.getAccessToken(1L)).thenReturn("glpat-test-token");
            when(tokenService.resolveServerUrl(1L)).thenReturn("https://gitlab.example.com");

            HttpGraphQlClient builtClient = mock(HttpGraphQlClient.class);
            when(clientFactory.withBearerTokenAndAttribute(
                            eq(baseClient),
                            eq("https://gitlab.example.com/api/graphql"),
                            eq("glpat-test-token"),
                            eq(GitLabWebClients.SCOPE_ID_ATTRIBUTE),
                            eq(1L),
                            any(GraphQlClientInterceptor.class)))
                    .thenReturn(builtClient);

            HttpGraphQlClient result = provider.forScope(1L);

            assertThat(result).isSameAs(builtClient);
            verify(clientFactory)
                    .withBearerTokenAndAttribute(
                            eq(baseClient),
                            eq("https://gitlab.example.com/api/graphql"),
                            eq("glpat-test-token"),
                            eq(GitLabWebClients.SCOPE_ID_ATTRIBUTE),
                            eq(1L),
                            any(GraphQlClientInterceptor.class));
        }

        @Test
        void shouldThrowWhenTokenServiceFails() {
            when(tokenService.getAccessToken(1L)).thenThrow(new IllegalStateException("Scope 1 is not active"));

            assertThatThrownBy(() -> provider.forScope(1L)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Nested
    class ForScopeWithCallerCredential {

        private static final String TOKEN = "synthetic-token-read-with-its-server";

        @Test
        void shouldSendTheCallersTokenToTheCallersServerForTheScope() {
            List<ClientRequest> sent = new CopyOnWriteArrayList<>();
            WebClient transport = WebClient.builder()
                    .exchangeFunction(request -> {
                        sent.add(request);
                        return Mono.just(ClientResponse.create(HttpStatus.OK)
                                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                .body("{\"data\":{\"probe\":true}}")
                                .build());
                    })
                    .build();
            var factory = new ProviderGraphQlClientFactory();
            var credentialHealth = mock(GitLabCredentialHealthFilter.class);
            when(credentialHealth.observe(7L, TOKEN, false)).thenReturn(Mono.empty());
            var bound = new GitLabGraphQlClientProvider(
                    factory.create(transport, name -> Mono.just("query Probe { probe }")),
                    tokenService,
                    rateLimitTracker,
                    factory,
                    credentialHealth);

            bound.forScope(7L, TOKEN, "https://gitlab.bound.example.test")
                    .documentName("Probe")
                    .execute()
                    .block();

            assertThat(sent).singleElement().satisfies(request -> {
                assertThat(request.url()).isEqualTo(URI.create("https://gitlab.bound.example.test/api/graphql"));
                assertThat(request.headers().get(HttpHeaders.AUTHORIZATION)).containsExactly("Bearer " + TOKEN);
                assertThat(request.attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE))
                        .contains(7L);
            });
            verify(credentialHealth).observe(7L, TOKEN, false);
            // The scope's own token and server are never read for this client.
            verifyNoInteractions(tokenService);
        }
    }

    @Nested
    class WithToken {

        @Test
        void shouldReadAnotherOriginAfterFiveRefusals() {
            var transport = WebClient.builder()
                    .exchangeFunction(request -> Mono.just(
                            "offline.example.test".equals(request.url().getHost())
                                    ? ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE)
                                            .build()
                                    : ClientResponse.create(HttpStatus.OK)
                                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                            .body("{\"data\":{\"probe\":true}}")
                                            .build()))
                    .build();
            var factory = new SilentModeGraphQlClientFactory(
                    new SilentModeGraphQlInterceptor(mock(OutboundEgressGuard.class)));
            var clients = new GitLabGraphQlClientProvider(
                    factory.create(transport, name -> Mono.just("query Probe { probe }")),
                    tokenService,
                    rateLimitTracker,
                    factory,
                    mock(GitLabCredentialHealthFilter.class));
            for (int i = 0; i < 5; i++) {
                var request = clients.withToken("offline", "https://offline.example.test")
                        .documentName("Probe");
                assertThatThrownBy(() -> request.execute().block())
                        .isInstanceOf(org.springframework.graphql.client.GraphQlTransportException.class);
            }
            assertThat(clients.withToken("online", "https://online.example.test")
                            .documentName("Probe")
                            .retrieve("probe")
                            .toEntity(Boolean.class)
                            .block())
                    .isTrue();
        }

        @Test
        void shouldBuildClientWithProvidedTokenAndUrl() {
            HttpGraphQlClient builtClient = mock(HttpGraphQlClient.class);
            when(clientFactory.withBearerToken(baseClient, "https://gitlab.com/api/graphql", "glpat-direct"))
                    .thenReturn(builtClient);

            HttpGraphQlClient result = provider.withToken("glpat-direct", "https://gitlab.com");

            assertThat(result).isSameAs(builtClient);
            verify(clientFactory).withBearerToken(baseClient, "https://gitlab.com/api/graphql", "glpat-direct");
        }
    }

    @Nested
    class RateLimitDelegation {

        @Test
        void updateRateLimitDelegates() {
            HttpHeaders headers = new HttpHeaders();
            provider.updateRateLimit(42L, headers);
            verify(rateLimitTracker).updateFromHeaders(eq(42L), eq(headers));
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
            assertThat(provider.waitIfRateLimitLow(42L)).isTrue();
            verify(rateLimitTracker).waitIfNeeded(42L);
        }

        @Test
        void getRateLimitRemainingDelegates() {
            when(rateLimitTracker.getRemaining(42L)).thenReturn(50);
            assertThat(provider.getRateLimitRemaining(42L)).isEqualTo(50);
            verify(rateLimitTracker).getRemaining(42L);
        }

        @Test
        void getRateLimitResetAtDelegates() {
            Instant resetAt = Instant.parse("2026-02-15T10:30:00Z");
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

package de.tum.cit.aet.hephaestus.connections.provider.outline.client;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Install;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** What each answer of Outline says about the stored key. */
class OutlineKeyObservationTest extends BaseUnitTest {

    private static final String SERVER_URL = "https://wiki.example.com";
    private static final String KEY = "ol_api_secret";
    private static final Grant GRANT =
            new Grant(42L, "team", SERVER_URL, new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 3L));

    private final OutlineAccess access = mock(OutlineAccess.class);

    @BeforeEach
    void setUp() {
        when(access.current(GRANT)).thenReturn(Optional.of(new Install(GRANT, Optional::empty)));
    }

    @ParameterizedTest
    @CsvSource({"401, authentication_required", "403, user_suspended"})
    void shouldReportARefusedKey(int status, String error) {
        var client = clientAnswering(status, "{\"ok\":false,\"error\":\"" + error + "\"}");

        assertThatThrownBy(() -> GRANT.call(access, () -> client.listCollections(SERVER_URL, KEY)))
                .isInstanceOf(OutlineApiException.class);

        verify(access).observeKey(GRANT, KEY, true);
    }

    @Test
    void shouldReportARefusalOfASubscriptionRemoval() {
        var client = clientAnswering(401, "{\"ok\":false}");

        assertThatThrownBy(() -> GRANT.call(access, () -> client.deleteWebhookSubscription(SERVER_URL, KEY, "sub-1")))
                .isInstanceOf(OutlineApiException.class);

        verify(access).observeKey(GRANT, KEY, true);
    }

    @Test
    void shouldReportAnAcceptedKey() {
        var client = clientAnswering(200, "{\"data\":[]}");

        GRANT.call(access, () -> client.listCollections(SERVER_URL, KEY));

        verify(access).observeKey(GRANT, KEY, false);
    }

    @ParameterizedTest
    @CsvSource({"403, authorization_error", "404, not_found", "429, rate_limit_exceeded", "503, unavailable"})
    void shouldSayNothingAboutTheKeyForAnotherFailure(int status, String error) {
        var client = clientAnswering(status, "{\"ok\":false,\"error\":\"" + error + "\"}");

        assertThatThrownBy(() -> GRANT.call(access, () -> client.listCollections(SERVER_URL, KEY)))
                .isInstanceOf(RuntimeException.class);

        verify(access, never()).observeKey(any(), any(), anyBoolean());
    }

    /** An admin's new key is checked before it is stored, so its refusal is not about the connection. */
    @Test
    void shouldReportNothingForAKeyWithoutAGrant() {
        var client = clientAnswering(401, "{\"ok\":false}");

        assertThatThrownBy(() -> client.validateToken(SERVER_URL, "ol_api_new"))
                .isInstanceOf(OutlineApiException.class);

        verify(access, never()).observeKey(any(), any(), anyBoolean());
    }

    private static OutlineApiClient clientAnswering(int status, String body) {
        return new OutlineApiClient(
                Retry.of("outlineRestApi", RetryConfig.custom().maxAttempts(1).build()),
                WebClient.builder()
                        .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                                .header("Content-Type", "application/json")
                                .body(body)
                                .build()))
                        .build(),
                new OutlineOriginPolicy(Set.of(SERVER_URL)));
    }
}

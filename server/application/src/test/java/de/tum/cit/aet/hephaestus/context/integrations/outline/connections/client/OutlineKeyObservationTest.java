package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/** What each answer of Outline says about the stored key. */
class OutlineKeyObservationTest extends BaseUnitTest {

    private static final String SERVER_URL = "https://wiki.example.com";
    private static final String KEY = "ol_api_secret";
    private static final Access GRANT = OutlineClientFixture.access(
            42L, "team", SERVER_URL, new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 3L));

    private final OutlineKeys access = mock(OutlineKeys.class);

    @ParameterizedTest
    @CsvSource({"401, authentication_required", "403, user_suspended"})
    void shouldReportARefusedKey(int status, String error) {
        var client = clientAnswering(status, "{\"ok\":false,\"error\":\"" + error + "\"}");

        assertThatThrownBy(() -> OutlineKeys.Attempt.call(
                        access, GRANT, () -> client.listCollections(SERVER_URL, KEY, Supplier::get)))
                .isInstanceOf(OutlineApiException.class);

        verify(access).observeKey(eq(GRANT), any(), eq(true));
    }

    @Test
    void shouldReportARefusalOfASubscriptionRemoval() {
        var client = clientAnswering(401, "{\"ok\":false}");

        assertThatThrownBy(() -> OutlineKeys.Attempt.call(
                        access, GRANT, () -> client.deleteWebhookSubscription(SERVER_URL, KEY, "sub-1")))
                .isInstanceOf(OutlineApiException.class);

        verify(access).observeKey(eq(GRANT), any(), eq(true));
    }

    @Test
    void shouldReportAnAcceptedKey() {
        var client = clientAnswering(200, "{\"data\":[]}");

        OutlineKeys.Attempt.call(access, GRANT, () -> client.listCollections(SERVER_URL, KEY, Supplier::get));

        verify(access).observeKey(eq(GRANT), any(), eq(false));
    }

    @ParameterizedTest
    @CsvSource({"403, authorization_error", "404, not_found", "429, rate_limit_exceeded", "503, unavailable"})
    void shouldSayNothingAboutTheKeyForAnotherFailure(int status, String error) {
        var client = clientAnswering(status, "{\"ok\":false,\"error\":\"" + error + "\"}");

        assertThatThrownBy(() -> OutlineKeys.Attempt.call(
                        access, GRANT, () -> client.listCollections(SERVER_URL, KEY, Supplier::get)))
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
        return OutlineClientFixture.client(
                request -> Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                        .header("Content-Type", "application/json")
                        .body(body)
                        .build()),
                SERVER_URL);
    }
}

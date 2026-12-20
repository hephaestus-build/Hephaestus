package de.tum.cit.aet.hephaestus.connections.outline.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

class OutlineCircuitBreakerTest extends BaseUnitTest {

    private static final String SERVER = "https://wiki.example.com";
    private final OutlineResilienceConfig config = new OutlineResilienceConfig();
    private final CircuitBreaker breaker =
            config.outlineRestApiCircuitBreaker(CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                    .minimumNumberOfCalls(2)
                    .recordExceptions(WebClientResponseException.class)
                    .build()));

    @Test
    void refusedKeyDoesNotBlockAnotherWorkspace() {
        WebClient web = WebClient.builder()
                .exchangeFunction(request -> Mono.just(
                        "Bearer valid".equals(request.headers().getFirst(HttpHeaders.AUTHORIZATION))
                                ? ClientResponse.create(HttpStatus.OK)
                                        .header(HttpHeaders.CONTENT_TYPE, "application/json")
                                        .body("{\"data\":[]}")
                                        .build()
                                : ClientResponse.create(HttpStatus.UNAUTHORIZED).build()))
                .build();
        var client = new OutlineApiClient(
                breaker, config.outlineRestApiRetry(), web, new OutlineOriginPolicy(Set.of(SERVER)));

        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> client.listDocuments(SERVER, "refused", "first"))
                    .isInstanceOf(OutlineApiException.class)
                    .hasMessageContaining("401");
        }

        assertThat(client.listDocuments(SERVER, "valid", "second")).isEmpty();
        assertThat(breaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404, 429})
    void clientResponsesDoNotCountAgainstOtherWorkspaces(int status) {
        recordResponse(status);
        assertThat(breaker.getMetrics().getNumberOfBufferedCalls()).isZero();
    }

    @Test
    void serverFailuresStillOpenTheCircuit() {
        recordResponse(503);
        recordResponse(503);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    private void recordResponse(int status) {
        var failure = WebClientResponseException.create(status, "test", HttpHeaders.EMPTY, new byte[0], null);
        assertThatThrownBy(() -> breaker.executeRunnable(() -> {
                    throw failure;
                }))
                .isSameAs(failure);
    }
}

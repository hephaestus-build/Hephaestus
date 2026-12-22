package de.tum.cit.aet.hephaestus.connections.provider.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class OutlineOriginIsolationTest extends BaseUnitTest {

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 404, 429, 503})
    void shouldReadAnotherOriginAfterFiveRefusals(int status) {
        String failing = "https://first.example.com";
        String healthy = "https://second.example.com";
        var calls = new AtomicInteger();
        WebClient web = WebClient.builder()
                .exchangeFunction(request -> {
                    calls.incrementAndGet();
                    if ("first.example.com".equals(request.url().getHost())) {
                        return Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                                .build());
                    }
                    assertThat(request.url().getHost()).isEqualTo("second.example.com");
                    return Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, "application/json")
                            .body("{\"data\":[]}")
                            .build());
                })
                .build();
        var once = Retry.of("once", RetryConfig.custom().maxAttempts(1).build());
        var client = new OutlineApiClient(once, web, new OutlineOriginPolicy(Set.of(failing, healthy)));

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> client.listDocuments(failing, "refused", "first"))
                    .isInstanceOf(status == 429 ? OutlineRateLimitedException.class : OutlineApiException.class);
        }
        assertThat(client.listDocuments(healthy, "valid", "second")).isEmpty();
        assertThat(calls).hasValue(6);
    }
}

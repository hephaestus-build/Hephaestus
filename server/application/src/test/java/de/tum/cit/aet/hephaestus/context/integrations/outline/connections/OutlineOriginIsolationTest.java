package de.tum.cit.aet.hephaestus.context.integrations.outline.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class OutlineOriginIsolationTest extends BaseUnitTest {

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 404, 429, 503})
    void shouldReadAnotherOriginAfterFiveRefusals(int status) {
        String failing = "https://first.example.com";
        String healthy = "https://second.example.com";
        var calls = new AtomicInteger();
        var client = OutlineClientFixture.client(
                request -> {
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
                },
                failing,
                healthy);

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> client.listDocuments(failing, "refused", "first", Supplier::get))
                    .isInstanceOf(status == 429 ? ThrottleException.class : OutlineApiException.class);
        }
        assertThat(client.listDocuments(healthy, "valid", "second", Supplier::get))
                .isEmpty();
        int refused = switch (status) {
            case 429 -> 1; // the others wait for the limit
            case 503 -> 15; // three attempts each
            default -> 5;
        };
        assertThat(calls).hasValue(refused + 1);
    }
}

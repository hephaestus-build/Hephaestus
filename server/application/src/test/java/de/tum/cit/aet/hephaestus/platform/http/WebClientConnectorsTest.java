package de.tum.cit.aet.hephaestus.platform.http;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.netty.handler.timeout.ReadTimeoutException;
import java.time.Duration;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

class WebClientConnectorsTest extends BaseUnitTest {
    /** The client of the connector itself, with a shorter limit, so that the two stalls end soon. */
    @Test
    @Timeout(45)
    void shouldEndRequestsWhenThePeerStopsBeforeOrAfterHeaders() {
        var http = (HttpClient) Objects.requireNonNull(
                ReflectionTestUtils.getField(WebClientConnectors.ssrfGuarded(true), "httpClient"));
        assertThat(http.configuration().responseTimeout()).isEqualTo(Duration.ofSeconds(30));
        var peer = HttpServer.create()
                .host("127.0.0.1")
                .port(0)
                .handle((request, response) -> request.uri().equals("/body")
                        ? response.chunkedTransfer(true).sendHeaders().then(Mono.never())
                        : Mono.never())
                .bindNow();
        try {
            var client = WebClient.builder()
                    .clientConnector(new ReactorClientHttpConnector(http.responseTimeout(Duration.ofMillis(200))))
                    .baseUrl("http://127.0.0.1:" + peer.port())
                    .build();

            var beforeHeaders = client.get()
                    .uri("/headers")
                    .retrieve()
                    .bodyToMono(String.class)
                    .materialize();
            var afterHeaders = client.get()
                    .uri("/body")
                    .retrieve()
                    .bodyToMono(String.class)
                    .materialize();
            var failures =
                    Objects.requireNonNull(Mono.zip(beforeHeaders, afterHeaders).block(Duration.ofSeconds(35)));

            assertThat(failures.getT1().getThrowable()).hasRootCauseInstanceOf(ReadTimeoutException.class);
            assertThat(failures.getT2().getThrowable()).hasRootCauseInstanceOf(ReadTimeoutException.class);
        } finally {
            peer.disposeNow();
        }
    }
}

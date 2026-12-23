package de.tum.cit.aet.hephaestus.platform.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.SocketEffect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.netty.http.client.HttpClient;

class TransientFailuresTest extends BaseUnitTest {

    static SocketEffect[] outagesInTheBody() {
        return new SocketEffect[] {new SocketEffect.CloseSocket(), SocketEffect.Stall.INSTANCE};
    }

    /** The headers of a success arrived, and then the connection closes or goes silent. */
    @ParameterizedTest
    @MethodSource("outagesInTheBody")
    void shouldCallAnAnswerThatBreaksOffInItsBodyAnOutage(SocketEffect outage) throws Exception {
        try (var provider = new MockWebServer()) {
            provider.start();
            provider.enqueue(new MockResponse.Builder()
                    .code(200)
                    .setHeader("Content-Type", "application/json")
                    .body("\"" + "a".repeat(100_000) + "\"")
                    .onResponseBody(outage)
                    .build());

            var failure = catchThrowable(() -> read(provider));

            assertThat(failure).isNotNull().isNotInstanceOf(WebClientRequestException.class);
            assertThat(TransientFailures.isTransient(failure)).as("%s", failure).isTrue();
        }
    }

    @Test
    void shouldCallAnAnswerThatNobodyCanReadNoOutage() throws Exception {
        try (var provider = new MockWebServer()) {
            provider.start();
            provider.enqueue(new MockResponse.Builder()
                    .code(200)
                    .setHeader("Content-Type", "application/json")
                    .body("{\"cut\":")
                    .build());

            var failure = catchThrowable(() -> read(provider, Answer.class));

            assertThat(failure).isNotNull();
            assertThat(TransientFailures.isTransient(failure)).as("%s", failure).isFalse();
        }
    }

    record Answer(String cut) {}

    private static void read(MockWebServer provider) {
        read(provider, String.class);
    }

    private static void read(MockWebServer provider, Class<?> answer) {
        WebClient.builder()
                .clientConnector(
                        new ReactorClientHttpConnector(HttpClient.create().responseTimeout(Duration.ofMillis(300))))
                .baseUrl(provider.url("/").toString())
                .build()
                .get()
                .retrieve()
                .bodyToMono(answer)
                .block();
    }
}

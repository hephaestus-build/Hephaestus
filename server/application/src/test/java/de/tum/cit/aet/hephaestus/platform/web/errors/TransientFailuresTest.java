package de.tum.cit.aet.hephaestus.platform.web.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.netty.channel.unix.Errors;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.SocketEffect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.transaction.CannotCreateTransactionException;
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

    /** The type of the failure depends on the platform: only Linux gives {@link Errors.NativeIoException}. */
    @Test
    void shouldCallAConnectionThatIsResetInTheBodyAnOutage() throws Exception {
        try (var provider = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            var headersArrived = new CountDownLatch(1);
            var server = Thread.ofVirtual().start(() -> resetAfter(provider, headersArrived));

            var failure = catchThrowable(() -> WebClient.create(
                            "http://" + provider.getInetAddress().getHostAddress() + ":" + provider.getLocalPort())
                    .get()
                    .exchangeToMono(response -> {
                        headersArrived.countDown();
                        return response.bodyToMono(String.class);
                    })
                    .block(Duration.ofSeconds(10)));
            server.join();

            assertThat(failure).isNotNull().isNotInstanceOf(WebClientRequestException.class);
            assertThat(TransientFailures.isTransient(failure)).as("%s", failure).isTrue();
        }
    }

    private static void resetAfter(ServerSocket provider, CountDownLatch headersArrived) {
        try (var connection = provider.accept()) {
            connection
                    .getOutputStream()
                    .write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 1000\r\n\r\nhalf"
                            .getBytes(StandardCharsets.US_ASCII));
            headersArrived.await();
            // With a linger time of zero, close sends a reset and not an end.
            connection.setSoLinger(true, 0);
        } catch (IOException | InterruptedException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** The class needs Netty's library for Linux to be made, so other platforms cannot create one. */
    @Test
    void shouldCallAResetOnLinuxAnOutageAlsoInsideOurOwnFailure() {
        var reset = mock(Errors.NativeIoException.class);

        assertThat(TransientFailures.isTransient(new UncheckedIOException(new IOException("no token", reset))))
                .isTrue();
        assertThat(TransientFailures.isTransient(new UncheckedIOException(new IOException("no token"))))
                .isFalse();
    }

    @Test
    void shouldTellAnOutageOfOurDatabaseFromOneOfAProvider() {
        var database = new CannotCreateTransactionException("no connection", new SQLTransientConnectionException());
        var provider = new UncheckedIOException(new SocketTimeoutException());

        assertThat(TransientFailures.isTransient(database)).isTrue();
        assertThat(TransientFailures.isTransientDatabase(database)).isTrue();
        assertThat(TransientFailures.isTransient(provider)).isTrue();
        assertThat(TransientFailures.isTransientDatabase(provider)).isFalse();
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

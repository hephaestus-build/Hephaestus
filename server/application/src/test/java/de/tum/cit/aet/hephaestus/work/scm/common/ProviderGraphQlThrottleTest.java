package de.tum.cit.aet.hephaestus.work.scm.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** Each limit that the provider sends is reported once, and a read that is held back is no limit of the provider. */
@Tag("unit")
class ProviderGraphQlThrottleTest {

    private static final String CALLER_EXCHANGE = "caller";
    private static final String ANSWER = "{\"data\":{\"viewer\":{\"id\":\"1\"}}}";

    private final MutableClock clock = MutableClock.atFixedInstant();
    private final AtomicInteger limits = new AtomicInteger();
    private final AtomicInteger requests = new AtomicInteger();
    private final Queue<ClientResponse> answers = new ArrayDeque<>();
    private final ProviderGraphQlThrottle throttle = new ProviderGraphQlThrottle(clock, limits::incrementAndGet);

    @Test
    void shouldReportALimitOnceAndNotTheReadsThatItHoldsBack() {
        answers.add(answer(HttpStatus.TOO_MANY_REQUESTS, "{}", "Retry-After", "60"));

        assertThat(read(client())).hasCauseInstanceOf(ProviderReply.ThrottleException.class);
        assertThat(read(client())).hasCauseInstanceOf(ProviderReply.ThrottleException.class);

        assertThat(requests).hasValue(1);
        assertThat(limits).hasValue(1);

        clock.advance(Duration.ofSeconds(61));
        answers.add(answer(HttpStatus.TOO_MANY_REQUESTS, "{}", "Retry-After", "60"));
        assertThat(read(client())).hasCauseInstanceOf(ProviderReply.ThrottleException.class);
        assertThat(limits).as("a second limit of the provider").hasValue(2);
    }

    @Test
    void shouldReportALimitThatOnlyTheBodyNames() {
        answers.add(answer(HttpStatus.OK, "{\"errors\":[{\"type\":\"RATE_LIMITED\",\"message\":\"Wait\"}]}"));

        assertThat(read(client())).hasCauseInstanceOf(ProviderReply.ThrottleException.class);

        assertThat(limits).hasValue(1);
    }

    @Test
    void shouldReportTheLimitOfACallerThatBringsItsOwnExchange() {
        var caller = callerWithOwnExchange();
        answers.add(answer(HttpStatus.TOO_MANY_REQUESTS, "{}", "Retry-After", "60"));
        // Only the header names this limit.
        answers.add(answer(HttpStatus.OK, "{\"errors\":[{\"message\":\"Refused\"}]}", "RateLimit-Remaining", "0"));

        assertThat(ProviderReply.refusalOf(Objects.requireNonNull(read(caller))))
                .as("the caller gets the answer itself")
                .isNotNull();
        assertThat(read(caller)).as("the caller gets the answer itself").isNull();

        assertThat(requests).as("nothing holds its reads back").hasValue(2);
        assertThat(limits).hasValue(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 401, 404, 502})
    void shouldNotReportAnotherAnswer(int status) {
        answers.add(answer(HttpStatus.valueOf(status), ANSWER));

        read(client());

        assertThat(requests).hasValue(1);
        assertThat(limits).hasValue(0);
    }

    private static @Nullable Throwable read(HttpGraphQlClient client) {
        return catchThrowable(
                () -> client.document("query { viewer { id } }").execute().block(Duration.ofSeconds(5)));
    }

    private HttpGraphQlClient callerWithOwnExchange() {
        return new ProviderGraphQlClientFactory()
                .withAttribute(client(), CALLER_EXCHANGE, new ProviderReply.Exchange());
    }

    private HttpGraphQlClient client() {
        return HttpGraphQlClient.builder(WebClient.builder()
                        .baseUrl("https://provider.example.test/graphql")
                        .filter(throttle.capture(CALLER_EXCHANGE))
                        .exchangeFunction(request -> Mono.fromSupplier(() -> {
                            requests.incrementAndGet();
                            return answers.remove();
                        }))
                        .build())
                .interceptor(throttle)
                .build();
    }

    private static ClientResponse answer(HttpStatus status, String body, String... header) {
        var response = ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body);
        if (header.length == 2) response.header(header[0], header[1]);
        return response.build();
    }
}

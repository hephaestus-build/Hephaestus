package de.tum.cit.aet.hephaestus.context.connections.integrations.calls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.net.SocketException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class ProviderReadsTest extends BaseUnitTest {
    private final ProviderReads reads = ProviderReadsFixture.withoutWaits();
    private static final String API = "Tracker REST";
    private static final Duration LONG = Duration.ofSeconds(30);

    private final AtomicInteger calls = new AtomicInteger();

    static Stream<RuntimeException> outages() {
        return Stream.of(
                answer(502),
                new IllegalStateException("read", new SocketException("reset")),
                new IllegalStateException("read", new IOException("the connection closed inside the body")),
                new IllegalStateException("read", new TimeoutException()));
    }

    @ParameterizedTest
    @MethodSource("outages")
    void shouldRepeatAReadAtMostTwiceAfterAnOutage(RuntimeException outage) {
        assertThatThrownBy(() -> reads.read(API, LONG, () -> {}, left -> fail(outage)))
                .isSameAs(outage);

        assertThat(calls).hasValue(3);
    }

    static Stream<RuntimeException> answers() {
        return Stream.of(
                answer(401),
                answer(403),
                answer(404),
                answer(429),
                limited(403, "Retry-After", "30"),
                limited(403, "X-RateLimit-Remaining", "0"),
                new ProviderReply.ThrottleException(Instant.parse("2026-12-22T12:00:00Z")),
                new IllegalArgumentException("a body that cannot be read"));
    }

    @ParameterizedTest
    @MethodSource("answers")
    void shouldNotRepeatAReadThatGotAnAnswerOrALimit(RuntimeException answer) {
        assertThatThrownBy(() -> reads.read(API, LONG, () -> {}, left -> fail(answer)))
                .isSameAs(answer);

        assertThat(calls).hasValue(1);
    }

    @Test
    void shouldAskBeforeEachAttemptWhetherTheCallMayStillBeMade() {
        var ended = new IllegalStateException("the grant ended");

        assertThatThrownBy(() -> reads.read(
                        API,
                        LONG,
                        () -> {
                            if (calls.get() == 1) throw ended;
                        },
                        left -> fail(answer(503))))
                .isSameAs(ended);

        assertThat(calls).hasValue(1);
    }

    @ParameterizedTest
    @MethodSource("outages")
    void shouldEndWhenTheCheckBeforeAnAttemptMeetsAnOutage(RuntimeException outage) {
        assertThatThrownBy(() -> reads.read(API, LONG, () -> fail(outage), left -> "an answer"))
                .isSameAs(outage);

        assertThat(calls).hasValue(1);
    }

    @Test
    void shouldRepeatAnAsynchronousReadInTheOrganizationOfItsCaller() {
        var organization = new OrganizationContext(7, "first.test", true);
        var seen = new ArrayList<Optional<OrganizationContext>>();

        organization
                .bind()
                .run(() -> reads.readAsync(API, LONG, left -> {
                            seen.add(OrganizationContext.current());
                            return seen.size() == 1 ? Mono.error(answer(502)) : Mono.just("an answer");
                        })
                        .block(LONG));

        assertThat(seen).containsExactly(Optional.of(organization), Optional.of(organization));
    }

    @Test
    void shouldGiveEachAttemptOnlyTheTimeThatIsLeft() {
        var given = new ArrayList<Duration>();

        assertThatThrownBy(() -> reads.read(API, LONG, () -> {}, left -> {
                    given.add(left);
                    return fail(answer(502));
                }))
                .isInstanceOf(WebClientResponseException.class);

        assertThat(given)
                .hasSize(3)
                .isSortedAccordingTo(Comparator.reverseOrder())
                .doesNotHaveDuplicates();
        assertThat(given.getFirst()).isLessThanOrEqualTo(LONG);
    }

    @Test
    void shouldEndWithTheFailureItselfWhenTheNextWaitWouldPassTheEnd() {
        var slow = new ProviderReads(Duration.ofSeconds(4));
        var outage = answer(502);

        assertThatThrownBy(() -> slow.read(API, Duration.ofSeconds(1), () -> {}, left -> fail(outage)))
                .isSameAs(outage);

        assertThat(calls).hasValue(1);
    }

    @ParameterizedTest
    @MethodSource("outages")
    void shouldRepeatAnAsyncReadAtMostTwiceAfterAnOutage(RuntimeException outage) {
        assertThatThrownBy(() -> reads.readAsync(API, LONG, left -> Mono.fromSupplier(() -> fail(outage)))
                        .block())
                .isSameAs(outage);

        assertThat(calls).hasValue(3);
    }

    @ParameterizedTest
    @MethodSource("answers")
    void shouldNotRepeatAnAsyncReadThatGotAnAnswerOrALimit(RuntimeException answer) {
        assertThatThrownBy(() -> reads.readAsync(API, LONG, left -> Mono.fromSupplier(() -> fail(answer)))
                        .block())
                .isSameAs(answer);

        assertThat(calls).hasValue(1);
    }

    @Test
    void shouldEndAnAsyncReadThatNobodyAnswersAtTheEndAfterOneAttempt() {
        StepVerifier.withVirtualTime(() -> new ProviderReads(Duration.ofSeconds(1))
                        .readAsync(
                                API,
                                LONG,
                                left -> Mono.<String>never().doOnSubscribe(ignored -> calls.incrementAndGet())))
                .expectSubscription()
                .expectNoEvent(LONG.minusMillis(1))
                .thenAwait(Duration.ofMillis(1))
                .verifyError(TimeoutException.class);

        assertThat(calls).hasValue(1);
    }

    @Test
    void shouldGiveARepeatedAsyncReadOnlyTheTimeThatIsLeft() {
        var given = new ArrayList<Duration>();

        StepVerifier.withVirtualTime(() -> new ProviderReads(Duration.ofSeconds(4)).readAsync(API, LONG, left -> {
                    given.add(left);
                    return given.size() == 1
                            ? Mono.delay(Duration.ofSeconds(10)).then(Mono.<String>error(answer(502)))
                            : Mono.never();
                }))
                .expectSubscription()
                .expectNoEvent(LONG.minusMillis(1))
                .thenAwait(Duration.ofMillis(1))
                .verifyError(TimeoutException.class);

        assertThat(given).containsExactly(LONG, Duration.ofSeconds(16));
    }

    @Test
    void shouldEndAnAsyncReadWithTheFailureItselfWhenTheNextWaitWouldPassTheEnd() {
        var outage = answer(502);

        assertThatThrownBy(() -> new ProviderReads(Duration.ofSeconds(4))
                        .readAsync(API, Duration.ofSeconds(1), left -> Mono.fromSupplier(() -> fail(outage)))
                        .block())
                .isSameAs(outage);

        assertThat(calls).hasValue(1);
    }

    @Test
    void shouldNameTheApiAndNothingOfTheFailureWhenAReadRepeats() {
        var outage = new IllegalStateException("private text", new SocketException("reset"));
        var logger = (Logger) LoggerFactory.getLogger(ProviderReads.class);
        var lines = new ListAppender<ILoggingEvent>();
        lines.start();
        logger.addAppender(lines);
        try {
            assertThatThrownBy(() -> reads.read(API, LONG, () -> {}, left -> fail(outage)))
                    .isSameAs(outage);
            assertThatThrownBy(() -> reads.readAsync(API, LONG, left -> Mono.fromSupplier(() -> fail(outage)))
                            .block())
                    .isSameAs(outage);
        } finally {
            logger.detachAppender(lines);
            lines.stop();
        }

        assertThat(lines.list).hasSize(4).allSatisfy(line -> {
            assertThat(line.getFormattedMessage()).contains(API).doesNotContain("private");
            assertThat(line.getThrowableProxy()).isNull();
        });
    }

    private String fail(RuntimeException failure) {
        calls.incrementAndGet();
        throw failure;
    }

    private static WebClientResponseException answer(int status) {
        return WebClientResponseException.create(status, "", HttpHeaders.EMPTY, new byte[0], null);
    }

    private static WebClientResponseException limited(int status, String header, String value) {
        var headers = new HttpHeaders();
        headers.set(header, value);
        return WebClientResponseException.create(status, "", headers, new byte[0], null);
    }
}

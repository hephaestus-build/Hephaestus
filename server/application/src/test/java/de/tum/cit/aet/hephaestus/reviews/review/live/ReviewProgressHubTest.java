package de.tum.cit.aet.hephaestus.reviews.review.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Reader;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Route;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Seen;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ReviewProgressHubTest extends BaseUnitTest {
    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final UUID REVIEW = UUID.randomUUID();
    private static final long ACCOUNT = 7;
    private static final int STREAMS_PER_SERVER = ReviewProgressHub.STREAMS_PER_ACCOUNT + 1;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ReviewLiveQueryService live = mock(ReviewLiveQueryService.class);
    private final AtomicInteger reads = new AtomicInteger();
    private volatile @Nullable String cursor = "a";
    private volatile Runnable duringRead = () -> {};
    private RecordedStream last = new RecordedStream();
    private final ReviewProgressHub hub =
            new ReviewProgressHub(live, meters, STREAMS_PER_SERVER, Duration.ofMillis(100), () -> {
                last = new RecordedStream();
                return last;
            });

    ReviewProgressHubTest() {
        when(live.check(any(), any())).thenAnswer(call -> {
            reads.incrementAndGet();
            // As a transaction does: the answer is what was committed when the read began.
            var read = cursor;
            duringRead.run();
            return Optional.ofNullable(read).map(ReviewProgressHubTest::seen);
        });
    }

    @AfterEach
    void stop() {
        hub.shutdown();
    }

    @Test
    void shouldReportAChangeThatCommitsDuringTheFirstRead() {
        duringRead = () -> {
            duringRead = () -> {};
            cursor = "b";
            hub.wake(REVIEW);
        };

        var stream = open(ACCOUNT, "a");

        await().atMost(WAIT).untilAsserted(() -> assertThat(stream.changed()).containsExactly("b"));
    }

    @Test
    void shouldSendTheStateAtOnceUnlessTheReaderAlreadyHasIt() {
        assertThat(open(ACCOUNT, "a").changed()).isEmpty();
        assertThat(open(ACCOUNT, "older").changed()).containsExactly("a");
        assertThat(open(ACCOUNT, "x".repeat(100_000)).changed()).containsExactly("a");
        assertThat(open(ACCOUNT, null).changed()).containsExactly("a");
    }

    @Test
    void shouldSendOneEventWhenOneChangeWakesTwiceAndNoneWhenTheReaderSeesNoChange() {
        var stream = open(ACCOUNT, "a");
        cursor = "b";
        hub.wake(REVIEW);
        hub.wake(REVIEW);
        await().atMost(WAIT).untilAsserted(() -> assertThat(stream.changed()).containsExactly("b"));
        assertThat(reads).as("the opening and one check for both wakes").hasValue(2);

        hub.wakeAll();
        await().atMost(WAIT).untilAsserted(() -> assertThat(reads).hasValue(3));
        hub.heartbeat();
        await().atMost(WAIT).untilAsserted(() -> assertThat(stream.comments()).containsExactly("connected", "ping"));
        assertThat(stream.changed())
                .as("a wake without a visible change leaves no trace, and the heartbeat pings")
                .containsExactly("b");
    }

    @Test
    void shouldFindALostWakeAtTheHeartbeat() {
        var stream = open(ACCOUNT, "a");
        cursor = "b";

        hub.heartbeat();

        await().atMost(WAIT).untilAsserted(() -> assertThat(stream.changed()).containsExactly("b"));
    }

    @Test
    void shouldEndTheStreamWithoutAnEventWhenTheAccessEndedOrCannotBeRead() {
        var ended = open(ACCOUNT, "a");
        cursor = null;
        hub.wake(REVIEW);
        await().atMost(WAIT).untilAsserted(() -> assertThat(ended.completed()).isTrue());
        assertThat(ended.changed()).isEmpty();
        assertThat(count(PracticeMetrics.REVIEW_STREAM_EVENTS, "access_ended")).isOne();

        cursor = "a";
        var unread = open(ACCOUNT, "a");
        duringRead = () -> {
            throw new QueryTimeoutException("simulated outage");
        };
        hub.wake(REVIEW);
        await().atMost(WAIT).untilAsserted(() -> assertThat(unread.completed()).isTrue());
        assertThat(unread.changed()).isEmpty();
        assertThat(count(PracticeMetrics.REVIEW_STREAM_EVENTS, "check_failed")).isOne();
        assertThat(hub.openStreams()).isZero();
    }

    @Test
    void shouldRefuseAReaderWithoutAccessAndKeepNothingOfTheRequest() {
        cursor = null;

        for (int i = 0; i <= ReviewProgressHub.STREAMS_PER_ACCOUNT; i++)
            assertThatThrownBy(() -> open(ACCOUNT, null)).isInstanceOf(EntityNotFoundException.class);

        assertThat(hub.openStreams()).isZero();
    }

    @Test
    void shouldLimitTheStreamsOfOneAccountAndOfTheServerAndGiveAPlaceBackWhenOneEnds() {
        var first = open(ACCOUNT, null);
        for (int i = 1; i < ReviewProgressHub.STREAMS_PER_ACCOUNT; i++) open(ACCOUNT, null);

        assertTooMany(ACCOUNT);
        open(ACCOUNT + 1, null);
        assertTooMany(ACCOUNT + 2);

        first.failSends();
        cursor = "b";
        hub.wake(REVIEW);
        await().atMost(WAIT).untilAsserted(() -> assertThat(first.completed()).isTrue());
        open(ACCOUNT, null);
        assertThat(count(PracticeMetrics.REVIEW_STREAM_REQUESTS, "limited")).isEqualTo(2);
    }

    @Test
    void shouldEndEveryStreamAndOpenNoneWhileTheServerStops() {
        hub.start();
        var stream = open(ACCOUNT, null);

        hub.stop();

        assertThat(stream.completed()).isTrue();
        assertThatThrownBy(() -> open(ACCOUNT, null))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    private void assertTooMany(long account) {
        assertThatThrownBy(() -> open(account, null))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }

    private RecordedStream open(long account, @Nullable String after) {
        hub.subscribe(new Reader(Route.STAFF, 1, REVIEW, null, account), after);
        return last;
    }

    private double count(String name, String outcome) {
        return Objects.requireNonNull(meters.find(name).tag("outcome", outcome).counter())
                .count();
    }

    private static Seen seen(String cursor) {
        var seen = mock(Seen.class);
        when(seen.cursor()).thenReturn(cursor);
        return seen;
    }
}

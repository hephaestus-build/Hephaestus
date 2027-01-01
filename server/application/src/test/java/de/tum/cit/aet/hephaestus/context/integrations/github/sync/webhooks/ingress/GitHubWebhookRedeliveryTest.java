package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import static de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture.changesWhen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRestApi;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubAppCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TwoOrganizations;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntFunction;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitHubWebhookRedeliveryTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-10-25T10:10:00Z");

    private MockWebServer github;
    private SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private GitHubWebhookRedelivery redelivery;
    private final List<Duration> waits = new ArrayList<>();
    private final AtomicBoolean changesAllowed = new AtomicBoolean(true);

    /** The stored position, which every job of one test shares as the servers share the database row. */
    private @Nullable Instant stored;

    @Mock
    private GitHubWebhookRedeliveryPositionRepository positions;

    @BeforeEach
    void setUp() throws IOException {
        github = new MockWebServer();
        github.start();
        lenient()
                .when(positions.findById(GitHubWebhookRedeliveryPosition.SINGLETON_ID))
                .thenAnswer(call -> Optional.ofNullable(stored)
                        .map(from -> new GitHubWebhookRedeliveryPosition(
                                GitHubWebhookRedeliveryPosition.SINGLETON_ID, from)));
        lenient().when(positions.save(any())).thenAnswer(call -> {
            GitHubWebhookRedeliveryPosition saved = call.getArgument(0);
            stored = saved.getReadFrom();
            return saved;
        });
        redelivery = jobAt(Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() throws IOException {
        github.close();
    }

    @Test
    void shouldRedeliverTheLatestAttemptOfEachEventThatNoAttemptDeliveredWhenTheReceiverFailed() throws Exception {
        respond(
                deliveries(
                        redelivery(11, "timed-out", 5, 0),
                        delivery(12, "timed-out", 15, 0),
                        redelivery(13, "recovered", 6, 202),
                        delivery(14, "refused", 7, 400),
                        redelivery(15, "exhausted", 8, 503),
                        redelivery(16, "exhausted", 18, 503),
                        redelivery(17, "exhausted", 28, 503),
                        redelivery(24, "exhausted", 38, 503),
                        redelivery(25, "exhausted", 48, 503),
                        delivery(18, "exhausted", 88, 503),
                        delivery(19, "unavailable", 12, 503),
                        delivery(20, "recovered", 25, 503),
                        redelivery(21, "original-gone", 30, 503)),
                next("v1_page2"));
        respond(
                // An original beyond the recovery window ends the read: GitHub no longer redelivers it.
                deliveries(delivery(22, "last-page", 55, 502), delivery(23, "original-gone", 72 * 60, 503)),
                next("v1_page3"));
        for (int i = 0; i < 3; i++)
            github.enqueue(new MockResponse.Builder().code(202).build());

        redelivery.redeliverFailed();

        List<RecordedRequest> requests = new ArrayList<>();
        for (int i = 0; i < 5; i++) requests.add(github.takeRequest());
        assertThat(requests)
                .extracting(request -> request.getMethod() + " " + request.getTarget())
                .containsExactly(
                        "GET /app/hook/deliveries?per_page=100",
                        "GET /app/hook/deliveries?per_page=100&cursor=v1_page2",
                        // Oldest original delivery first: 55, 15 and 12 minutes ago.
                        "POST /app/hook/deliveries/22/attempts",
                        "POST /app/hook/deliveries/11/attempts",
                        "POST /app/hook/deliveries/19/attempts");
        assertThat(requests)
                .allSatisfy(request ->
                        assertThat(request.getHeaders().get("Authorization")).isEqualTo("Bearer app-jwt"));
        assertThat(github.getRequestCount()).isEqualTo(5);
        assertThat(outcome("requested")).isEqualTo(3);
        assertThat(meters.get("github.webhook.unrecovered").gauge().value()).isEqualTo(1);
    }

    @Test
    void shouldRedeliverAnEventThatFailedAWeekendAgoWhenNoRunStoredAPosition() throws Exception {
        respond(
                deliveries(delivery(41, "friday-evening", 62 * 60, 503), delivery(42, "beyond-github", 72 * 60, 503)),
                next("v1_older"));
        github.enqueue(new MockResponse.Builder().code(202).build());

        redelivery.redeliverFailed();

        github.takeRequest();
        assertThat(github.takeRequest().getTarget()).isEqualTo("/app/hook/deliveries/41/attempts");
        assertThat(github.getRequestCount())
                .as("no older page and no request for the delivery that GitHub no longer keeps")
                .isEqualTo(2);
    }

    @Test
    void shouldReadTheDeliveriesOfTheAppOnceWhenTheInstallationHasTwoOrganizations() {
        respond(deliveries(), null);
        respond(deliveries(), null);

        TwoOrganizations.visitedBy(redelivery).redeliverFailed();

        assertThat(github.getRequestCount()).isOne();
    }

    @Test
    void shouldReadBackOnlyTheWindowWhenThePreviousRunReadEverything() throws Exception {
        SettableClock clock = new SettableClock(NOW);
        GitHubWebhookRedelivery job = jobAt(clock);
        respond(deliveries(delivery(43, "fine", 1, 202)), null);
        job.redeliverFailed();

        clock.set(NOW.plus(GitHubWebhookRedelivery.INTERVAL));
        respond(
                deliveries(delivery(44, "fresh", 0, 202), delivery(45, "older-than-the-window", 190, 503)),
                next("v1_older"));
        job.redeliverFailed();

        assertThat(github.getRequestCount())
                .as("one listing for each run, no older page and no redelivery")
                .isEqualTo(2);
    }

    @Test
    void shouldKeepAnEventThatACatchUpFoundInViewWhenItsRedeliveryFailedAgain() throws Exception {
        SettableClock clock = new SettableClock(NOW);
        GitHubWebhookRedelivery job = jobAt(clock);
        respond(deliveries(delivery(46, "friday-evening", 62 * 60, 503)), null);
        github.enqueue(new MockResponse.Builder().code(202).build());
        job.redeliverFailed();

        clock.set(NOW.plus(GitHubWebhookRedelivery.INTERVAL));
        respond(
                deliveries(redelivery(47, "friday-evening", 0, 503), delivery(46, "friday-evening", 62 * 60, 503)),
                null);
        github.enqueue(new MockResponse.Builder().code(202).build());
        job.redeliverFailed();

        github.takeRequest();
        github.takeRequest();
        github.takeRequest();
        assertThat(github.takeRequest().getTarget())
                .as("the next run still sees its original, so its next attempt is due")
                .isEqualTo("/app/hook/deliveries/47/attempts");
    }

    @Test
    void shouldReadTheWholeGapWhenRunsDidNotStartForADay() throws Exception {
        SettableClock clock = new SettableClock(NOW);
        GitHubWebhookRedelivery job = jobAt(clock);
        respond(deliveries(delivery(48, "fine", 1, 202)), null);
        job.redeliverFailed();

        // The database refused the lock for 30 hours, so no run started.
        clock.set(NOW.plus(Duration.ofHours(30)));
        // Failed an hour after the last run; minutes count back from the first run, so this one is ahead of it.
        respond(deliveries(delivery(49, "during-the-outage", -60, 503)), null);
        github.enqueue(new MockResponse.Builder().code(202).build());
        job.redeliverFailed();

        github.takeRequest();
        github.takeRequest();
        assertThat(github.takeRequest().getTarget()).isEqualTo("/app/hook/deliveries/49/attempts");
    }

    @Test
    void shouldNotCountEventsThatUsedTheirAttemptsLongAgoWhenNoRunStoredAPosition() {
        List<String> attempts = new ArrayList<>();
        // Newest first, as GitHub lists them: the last attempt failed 50 hours ago.
        for (int i = 0; i < GitHubWebhookRedelivery.MAX_ATTEMPTS - 1; i++)
            attempts.add(redelivery(90 + i, "spent-on-monday", 50 * 60 + 10 * i, 503));
        attempts.add(delivery(89, "spent-on-monday", 52 * 60, 503));
        respond(deliveries(attempts.toArray(String[]::new)), null);

        redelivery.redeliverFailed();

        assertThat(meters.get("github.webhook.unrecovered").gauge().value()).isZero();
        assertThat(github.getRequestCount()).isOne();
    }

    @Test
    void shouldCountARefusedRedeliveryAndKeepTryingTheOthersWhenGitHubRefusesOne() throws Exception {
        respond(deliveries(delivery(31, "first", 1, 503), delivery(32, "second", 2, 0)), null);
        github.enqueue(new MockResponse.Builder().code(422).build());
        github.enqueue(new MockResponse.Builder().code(202).build());

        redelivery.redeliverFailed();

        github.takeRequest();
        assertThat(github.takeRequest().getTarget()).isEqualTo("/app/hook/deliveries/32/attempts");
        assertThat(github.takeRequest().getTarget()).isEqualTo("/app/hook/deliveries/31/attempts");
        assertThat(outcome("refused")).isEqualTo(1);
        assertThat(outcome("requested")).isEqualTo(1);
    }

    @Test
    void shouldCountTheRunAsUnavailableWhenGitHubDoesNotListTheDeliveries() {
        github.enqueue(new MockResponse.Builder().code(401).build());

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount()).isEqualTo(1);
        assertThat(outcome("unavailable")).isEqualTo(1);
        assertThat(outcome("requested")).isZero();
    }

    @Test
    void shouldRedeliverAnEventThatTheReceiverAnsweredWithARedirect() throws Exception {
        respond(deliveries(delivery(41, "redirected", 3, 302)), null);
        github.enqueue(new MockResponse.Builder().code(202).build());

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount()).isEqualTo(2);
        github.takeRequest();
        assertThat(github.takeRequest().getTarget()).isEqualTo("/app/hook/deliveries/41/attempts");
        assertThat(outcome("requested")).isEqualTo(1);
    }

    @Test
    void shouldReadFromTheStoredPositionWhenAServerStarts() {
        respond(deliveries(delivery(61, "fine", 1, 202)), null);
        redelivery.redeliverFailed();

        SettableClock later = new SettableClock(NOW.plus(GitHubWebhookRedelivery.INTERVAL));
        respond(
                deliveries(delivery(62, "fresh", 0, 202), delivery(63, "older-than-the-window", 190, 503)),
                next("v1_older"));
        jobAt(later).redeliverFailed();

        assertThat(github.getRequestCount())
                .as("the new server reads no older page than the run before it left open")
                .isEqualTo(2);
        assertThat(stored).isEqualTo(later.instant().minus(GitHubWebhookRedelivery.WINDOW));
    }

    @Test
    void shouldKeepThePositionWhenARunStopsBeforeItHandledEveryDelivery() throws Exception {
        Instant before = NOW.minus(Duration.ofHours(30));
        stored = before;
        respond(deliveries(delivery(64, "first", 40, 503), delivery(65, "second", 20, 503)), null);
        github.enqueue(new MockResponse.Builder().code(202).build());
        GitHubWebhookRedelivery crashing = new GitHubWebhookRedelivery(
                app(github), Clock.fixed(NOW, ZoneOffset.UTC), meters, positions, changesWhen(() -> true), duration -> {
                    throw new IllegalStateException("the server stopped");
                });

        assertThatThrownBy(crashing::redeliverFailed).isInstanceOf(IllegalStateException.class);

        assertThat(stored).isEqualTo(before);
    }

    @Test
    void shouldRequestNothingAndKeepThePositionUntilTheServerMayChangeSomethingAtAProvider() throws Exception {
        Instant before = NOW.minus(Duration.ofHours(30));
        stored = before;
        changesAllowed.set(false);
        respond(deliveries(delivery(66, "waiting", 40, 503)), null);

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount()).as("only the reading").isEqualTo(1);
        assertThat(stored).isEqualTo(before);

        changesAllowed.set(true);
        respond(deliveries(delivery(66, "waiting", 40, 503)), null);
        github.enqueue(new MockResponse.Builder().code(202).build());

        redelivery.redeliverFailed();

        github.takeRequest();
        github.takeRequest();
        assertThat(github.takeRequest().getTarget()).isEqualTo("/app/hook/deliveries/66/attempts");
        assertThat(stored).isAfter(before);
    }

    @Test
    void shouldRequestNoFurtherRedeliveryWhenAnAdminHoldsChangesDuringTheRun() throws Exception {
        respond(deliveries(delivery(67, "first", 40, 503), delivery(68, "second", 20, 503)), null);
        github.enqueue(new MockResponse.Builder().code(202).build());
        GitHubWebhookRedelivery held = new GitHubWebhookRedelivery(
                app(github),
                Clock.fixed(NOW, ZoneOffset.UTC),
                meters,
                positions,
                changesWhen(changesAllowed::get),
                duration -> changesAllowed.set(false));

        held.redeliverFailed();

        assertThat(github.getRequestCount())
                .as("the reading and one redelivery")
                .isEqualTo(2);
        assertThat(stored).isNull();
    }

    @Test
    void shouldKeepThePositionWhenGitHubDoesNotListTheDeliveries() {
        Instant before = NOW.minus(Duration.ofHours(30));
        stored = before;
        for (int attempt = 0; attempt < 3; attempt++)
            github.enqueue(new MockResponse.Builder().code(502).build());

        redelivery.redeliverFailed();

        assertThat(stored).isEqualTo(before);
        assertThat(meters.get("github.webhook.redelivery.position.age")
                        .timeGauge()
                        .value(TimeUnit.HOURS))
                .isEqualTo(30);
    }

    @Test
    void shouldRedeliverNothingAndKeepThePositionWhenGitHubFailsOnALaterPage() {
        Instant before = NOW.minus(Duration.ofHours(30));
        stored = before;
        respond(deliveries(delivery(81, "missed", 5, 503)), next("page2"));
        for (int attempt = 0; attempt < 3; attempt++)
            github.enqueue(new MockResponse.Builder().code(502).build());

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount())
                .as("a page and three attempts at the next one: a part of the list does not show every attempt of an"
                        + " event")
                .isEqualTo(4);
        assertThat(outcome("unavailable")).isOne();
        assertThat(stored).isEqualTo(before);
    }

    /** A long outage of a busy App: the failures lie behind more than 10,000 newer deliveries. */
    @Test
    void shouldRedeliverAnEventBehindManyThousandNewerDeliveries() throws Exception {
        stored = NOW.minus(Duration.ofHours(60));
        for (int page = 1; page <= 101; page++) {
            String[] newer = new String[100];
            for (int i = 0; i < newer.length; i++)
                newer[i] = delivery(100L * page + i, "newer-" + page + "-" + i, page, 202);
            respond(deliveries(newer), next("page" + (page + 1)));
        }
        respond(deliveries(delivery(12, "missed", 59 * 60, 503)), null);
        github.enqueue(new MockResponse.Builder().code(202).build());

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount()).isEqualTo(103);
        for (int i = 0; i < 102; i++) github.takeRequest();
        assertThat(github.takeRequest().getTarget()).isEqualTo("/app/hook/deliveries/12/attempts");
        assertThat(outcome("truncated")).isZero();
        assertThat(stored)
                .as("the event stays in view until it is delivered")
                .isEqualTo(NOW.minus(Duration.ofHours(59)));
    }

    @Test
    void shouldStillRedeliverWhenReadingTheDeliveriesUsesItsWholeTime() {
        // Every page has a failure, and each reading of the time takes 10 seconds.
        endlessDeliveries(page -> deliveries(delivery(page, "missed-" + page, page, 503)));

        jobAt(new TickingClock(NOW, Duration.ofSeconds(10))).redeliverFailed();

        assertThat(outcome("truncated")).isOne();
        assertThat(outcome("requested"))
                .as("every failure on the 29 pages, although the reading took five minutes")
                .isEqualTo(29);
    }

    @Test
    void shouldGiveNoCountOfLostEventsWhenTheRunStoppedEarlyAndFoundNone() {
        endlessDeliveries(page -> deliveries(delivery(page, "delivered-" + page, page, 202)));

        jobAt(new TickingClock(NOW, Duration.ofSeconds(10))).redeliverFailed();

        assertThat(outcome("truncated")).isOne();
        assertThat(unrecovered()).isNaN();
    }

    @Test
    void shouldCountTheLostEventsItFoundWhenTheRunStoppedEarly() {
        endlessDeliveries(page -> page > 1
                ? deliveries(delivery(page, "delivered-" + page, 100 + page, 202))
                : deliveries(
                        redelivery(11, "lost", 8, 503),
                        redelivery(12, "lost", 18, 503),
                        redelivery(13, "lost", 28, 503),
                        redelivery(14, "lost", 38, 503),
                        redelivery(15, "lost", 48, 503),
                        delivery(16, "lost", 88, 503)));

        jobAt(new TickingClock(NOW, Duration.ofSeconds(10))).redeliverFailed();

        assertThat(outcome("truncated")).isOne();
        assertThat(unrecovered()).isOne();
    }

    @Test
    void shouldStopReportingACountWhenNoLaterRunReadsTheDeliveries() {
        SettableClock clock = new SettableClock(NOW);
        GitHubWebhookRedelivery job = jobAt(clock);
        respond(deliveries(delivery(17, "delivered", 5, 202)), null);
        job.redeliverFailed();
        assertThat(unrecovered()).isZero();

        clock.set(NOW.plus(GitHubWebhookRedelivery.COUNT_VALID));
        github.enqueue(new MockResponse.Builder().code(401).build());
        job.redeliverFailed();
        assertThat(unrecovered()).as("still the count of the last run").isZero();

        clock.set(NOW.plus(GitHubWebhookRedelivery.COUNT_VALID).plusSeconds(1));
        assertThat(unrecovered()).isNaN();
    }

    @Test
    void shouldGiveNoCountOfLostEventsBeforeTheFirstRun() {
        assertThat(unrecovered()).isNaN();
    }

    @Test
    void shouldLeaveAloneAnEventThatNoHandlerReads() {
        respond(
                deliveries(
                        unhandled(66, "due", 5),
                        unhandled(67, "spent", 6),
                        unhandled(68, "spent", 16),
                        unhandled(69, "spent", 26),
                        unhandled(70, "spent", 36),
                        unhandled(71, "spent", 46),
                        unhandled(72, "spent", 86)),
                null);

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount()).as("the listing only").isOne();
        assertThat(meters.get("github.webhook.unrecovered").gauge().value()).isZero();
        assertThat(stored).isEqualTo(NOW.minus(GitHubWebhookRedelivery.WINDOW));
    }

    @Test
    void shouldAskGitHubNothingWhenTheAppIsNotConfigured() {
        var job = new GitHubWebhookRedelivery(
                GitHubAppCallsFixture.notConfigured(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                meters,
                positions,
                changesWhen(changesAllowed::get),
                waits::add);

        job.redeliverFailed();

        assertThat(outcome("unavailable")).as("no attempt to ask GitHub").isZero();
        assertThat(github.getRequestCount()).isZero();
    }

    @Test
    void shouldWaitForTheNextDueTimeInsteadOfRedeliveringOnEveryRun() {
        respond(
                deliveries(
                        redelivery(51, "waiting", 4, 503),
                        redelivery(52, "waiting", 14, 503),
                        delivery(53, "waiting", 15, 503)),
                null);

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount())
                .as("only the listing: the third redelivery is due at 20 minutes")
                .isOne();
        assertThat(meters.get("github.webhook.unrecovered").gauge().value()).isZero();
    }

    @Test
    void shouldOutlastABrokerStallOfAnHourAtEveryPhaseOfTheRuns() throws IOException {
        for (Duration stall = Duration.ofMinutes(5);
                stall.compareTo(Duration.ofHours(1)) <= 0;
                stall = stall.plusMinutes(5)) {
            for (Duration phase : RUN_PHASES) {
                assertThat(attemptsThrough(stall, phase))
                        .as("an event that fails through a %s stall, first run %s after it", stall, phase)
                        .isPositive();
            }
        }
    }

    @Test
    void shouldKeepAnAttemptInReserveThroughTheSlowestRecoveryMeasured() throws IOException {
        for (Duration phase : RUN_PHASES) {
            assertThat(attemptsThrough(SLOWEST_RECOVERY_MEASURED, phase))
                    .as("attempts used, first run %s after the failure", phase)
                    .isPositive()
                    .isLessThan(GitHubWebhookRedelivery.MAX_ATTEMPTS);
        }
    }

    @Test
    void shouldCountAnEventAsUnrecoveredWhenTheStallOutlastsEveryAttempt() throws IOException {
        for (Duration phase : RUN_PHASES) {
            assertThat(attemptsThrough(GitHubWebhookRedelivery.WINDOW, phase)).isEqualTo(EXHAUSTED);
            assertThat(lastRunMeters.get("github.webhook.unrecovered").gauge().value())
                    .isOne();
        }
    }

    @Test
    void shouldStopRequestingAtTheRedeliveryBudgetAndRedeliverTheOldestEventsFirst() throws Exception {
        // Each reading of the time moves it on by 100 seconds, so the redelivery budget ends after the second request.
        GitHubWebhookRedelivery budgeted = new GitHubWebhookRedelivery(
                app(github),
                new TickingClock(NOW, Duration.ofSeconds(100)),
                meters,
                positions,
                changesWhen(changesAllowed::get),
                waits::add);
        respond(
                deliveries(
                        delivery(61, "newer", 10, 503),
                        delivery(62, "oldest", 50, 503),
                        delivery(63, "older", 30, 503)),
                null);
        github.enqueue(new MockResponse.Builder().code(202).build());
        github.enqueue(new MockResponse.Builder().code(202).build());

        budgeted.redeliverFailed();

        assertThat(github.getRequestCount())
                .as("the newest event waits for the next run")
                .isEqualTo(3);
        github.takeRequest();
        assertThat(github.takeRequest().getTarget()).isEqualTo("/app/hook/deliveries/62/attempts");
        assertThat(github.takeRequest().getTarget()).isEqualTo("/app/hook/deliveries/63/attempts");
        assertThat(outcome("requested")).isEqualTo(2);
    }

    @Test
    void shouldOnlyProbeTheReceiverWhenItFailedTheLastRedeliveriesInARow() throws Exception {
        respond(deliveries(failedRedeliveries(GitHubWebhookRedelivery.FAILURES_IN_A_ROW + 2, null)), null);
        for (int i = 0; i < GitHubWebhookRedelivery.PROBES; i++)
            github.enqueue(new MockResponse.Builder().code(202).build());

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount())
                .as("the listing and the probes, not the %d due events", GitHubWebhookRedelivery.FAILURES_IN_A_ROW + 2)
                .isEqualTo(1 + GitHubWebhookRedelivery.PROBES);
        github.takeRequest();
        assertThat(github.takeRequest().getTarget())
                .as("the oldest event probes first, with its latest attempt")
                .isEqualTo("/app/hook/deliveries/2011/attempts");
        assertThat(outcome("paused")).isEqualTo(1);
    }

    @Test
    void shouldRedeliverEveryDueEventAgainOnceARedeliverySucceeded() {
        int due = GitHubWebhookRedelivery.FAILURES_IN_A_ROW + 2;
        respond(deliveries(failedRedeliveries(due, redelivery(99, "probe", 0, 202))), null);
        for (int i = 0; i < due; i++)
            github.enqueue(new MockResponse.Builder().code(202).build());

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount()).isEqualTo(1 + due);
        assertThat(outcome("paused")).isZero();
        assertThat(waits)
                .as("one pause between two requests")
                .hasSize(due - 1)
                .containsOnly(GitHubWebhookRedelivery.PACE);
    }

    @Test
    void shouldStopTheRunWhenGitHubLimitsTheRateOfRequests() {
        respond(deliveries(delivery(71, "first", 30, 503), delivery(72, "second", 20, 503)), null);
        github.enqueue(new MockResponse.Builder().code(429).build());

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount())
                .as("the listing and the limited request")
                .isEqualTo(2);
        assertThat(outcome("refused")).isEqualTo(1);
    }

    /**
     * Events whose original failed and whose one redelivery failed with a 504 from an unready receiver, the
     * newest redelivery first. Originals are 20 minutes old and older, so each event's next redelivery is due.
     */
    private static String[] failedRedeliveries(int events, @Nullable String newest) {
        List<String> attempts = new ArrayList<>();
        if (newest != null) attempts.add(newest);
        for (int i = 0; i < events; i++) {
            attempts.add(redelivery(2000 + i, "event-" + i, 1 + i, 504));
        }
        for (int i = 0; i < events; i++) {
            attempts.add(delivery(1000 + i, "event-" + i, 20 + i, 503));
        }
        return attempts.toArray(String[]::new);
    }

    @Test
    void shouldStopTheRunAfterGitHubRefusedRequestsInARowAndLeaveTheRestDue() {
        int due = GitHubWebhookRedelivery.REFUSALS_IN_A_ROW + 3;
        List<String> attempts = new ArrayList<>();
        for (int i = 0; i < due; i++) attempts.add(delivery(80 + i, "refused-" + i, 30 + i, 503));
        respond(deliveries(attempts.toArray(String[]::new)), null);
        for (int i = 0; i < due; i++)
            github.enqueue(new MockResponse.Builder().code(422).build());

        redelivery.redeliverFailed();

        assertThat(github.getRequestCount())
                .as(
                        "the listing and %d refused requests; the other events keep their attempts",
                        GitHubWebhookRedelivery.REFUSALS_IN_A_ROW)
                .isEqualTo(1 + GitHubWebhookRedelivery.REFUSALS_IN_A_ROW);
        assertThat(outcome("refused")).isEqualTo(GitHubWebhookRedelivery.REFUSALS_IN_A_ROW);
    }

    @Test
    void shouldEndEveryRunInsideItsLock() {
        Duration lastRequest = GitHubWebhookRedelivery.LONGEST_CALL;
        Duration longestRun = GitHubWebhookRedelivery.READ_BUDGET
                .plus(lastRequest)
                .plus(GitHubWebhookRedelivery.REDELIVERY_BUDGET)
                .plus(GitHubWebhookRedelivery.PACE)
                .plus(lastRequest);

        assertThat(longestRun).isLessThan(Duration.parse(GitHubWebhookRedelivery.LOCK_AT_MOST));
    }

    /** A clock that moves on by one step each time the job reads it. */
    private static final class TickingClock extends Clock {

        private final Duration step;
        private Instant next;

        TickingClock(Instant start, Duration step) {
            this.next = start;
            this.step = step;
        }

        @Override
        public Instant instant() {
            Instant now = next;
            next = next.plus(step);
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private static final int EXHAUSTED = -1;

    /** The slowest recovery on staging, from an event's first failure to its 202, under the earlier schedule. */
    private static final Duration SLOWEST_RECOVERY_MEASURED = Duration.ofSeconds(2208);

    /** When the first run comes after a failed delivery: every minute of one interval. */
    private static final List<Duration> RUN_PHASES = phases();

    private SimpleMeterRegistry lastRunMeters = new SimpleMeterRegistry();

    private static List<Duration> phases() {
        List<Duration> phases = new ArrayList<>();
        for (Duration phase = Duration.ofMinutes(1);
                phase.compareTo(GitHubWebhookRedelivery.INTERVAL) <= 0;
                phase = phase.plusMinutes(1)) {
            phases.add(phase);
        }
        return phases;
    }

    /**
     * Runs the job every interval, from {@code firstRun} after one event's failed delivery, against a GitHub whose
     * delivery log fails every delivery made before {@code stall} ends.
     *
     * @return the attempts the event took, or {@link #EXHAUSTED}
     */
    private int attemptsThrough(Duration stall, Duration firstRun) throws IOException {
        stored = null;
        SettableClock clock = new SettableClock(NOW);
        DeliveryLog log = new DeliveryLog(NOW, NOW.plus(stall), clock);
        try (MockWebServer stalled = new MockWebServer()) {
            stalled.setDispatcher(log);
            stalled.start();
            lastRunMeters = new SimpleMeterRegistry();
            GitHubWebhookRedelivery job = new GitHubWebhookRedelivery(
                    app(stalled), clock, lastRunMeters, positions, changesWhen(() -> true), duration -> {});
            for (Instant run = NOW.plus(firstRun);
                    run.isBefore(NOW.plus(GitHubWebhookRedelivery.WINDOW));
                    run = run.plus(GitHubWebhookRedelivery.INTERVAL)) {
                clock.set(run);
                job.redeliverFailed();
                if (log.delivered()) return log.attempts();
            }
        }
        return EXHAUSTED;
    }

    /** GitHub's delivery log of one event: a redelivery request adds an attempt that fails until the stall ends. */
    private static final class DeliveryLog extends Dispatcher {

        private final Instant stallEnds;
        private final SettableClock clock;
        private final List<String> attempts = new ArrayList<>();
        private boolean delivered;

        DeliveryLog(Instant failedAt, Instant stallEnds, SettableClock clock) {
            this.stallEnds = stallEnds;
            this.clock = clock;
            attempts.add(attemptAt(1, failedAt, false, 503));
        }

        @Override
        public MockResponse dispatch(RecordedRequest request) {
            if ("GET".equals(request.getMethod())) {
                return new MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "application/json")
                        .body(deliveries(attempts.toArray(String[]::new)))
                        .build();
            }
            Instant now = clock.instant();
            delivered = !now.isBefore(stallEnds);
            attempts.addFirst(attemptAt(attempts.size() + 1L, now, true, delivered ? 202 : 503));
            return new MockResponse.Builder().code(202).build();
        }

        boolean delivered() {
            return delivered;
        }

        int attempts() {
            return attempts.size();
        }
    }

    /** A clock the scenario moves from run to run; within a run it stands still. */
    private static final class SettableClock extends Clock {

        private Instant now;

        SettableClock(Instant now) {
            this.now = now;
        }

        void set(Instant instant) {
            now = instant;
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    /** A job of a server of its own: in one registry, the gauges of the first job would hide those of a later one. */
    private GitHubWebhookRedelivery jobAt(Clock clock) {
        meters = new SimpleMeterRegistry();
        return new GitHubWebhookRedelivery(
                app(github), clock, meters, positions, changesWhen(changesAllowed::get), waits::add);
    }

    private static String next(String cursor) {
        return "<" + GitHubRestApi.BASE_URL + "/app/hook/deliveries?per_page=100&cursor=" + cursor + ">; rel=\"next\"";
    }

    private static GitHubAppCalls app(MockWebServer server) {
        return GitHubAppCallsFixture.over(
                GitHubCallsFixture.answeredBy(server.url("/").toString()));
    }

    private double outcome(String outcome) {
        return meters.get("github.webhook.redelivery")
                .tag("outcome", outcome)
                .counter()
                .count();
    }

    private double unrecovered() {
        return meters.get("github.webhook.unrecovered").gauge().value();
    }

    /** A delivery list whose every page names another page, so only a bound of the run ends the reading. */
    private void endlessDeliveries(IntFunction<String> body) {
        github.setDispatcher(new Dispatcher() {
            private int page;

            @Override
            public MockResponse dispatch(RecordedRequest request) {
                if ("POST".equals(request.getMethod()))
                    return new MockResponse.Builder().code(202).build();
                page++;
                return new MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "application/json")
                        .addHeader("Link", next("page" + page))
                        .body(body.apply(page))
                        .build();
            }
        });
    }

    private void respond(String body, @Nullable String link) {
        var response = new MockResponse.Builder().code(200).addHeader("Content-Type", "application/json");
        if (link != null) response.addHeader("Link", link);
        github.enqueue(response.body(body).build());
    }

    private static String deliveries(String... deliveries) {
        return "[" + String.join(",", deliveries) + "]";
    }

    private static String delivery(long id, String guid, int minutesAgo, int statusCode) {
        return attempt(id, guid, minutesAgo, statusCode, false);
    }

    private static String redelivery(long id, String guid, int minutesAgo, int statusCode) {
        return attempt(id, guid, minutesAgo, statusCode, true);
    }

    /** A failed attempt of an event type that no handler reads; the first of its event is the original. */
    private static String unhandled(long id, String guid, int minutesAgo) {
        boolean redelivery = id != 66 && id != 72;
        return attempt(id, guid, minutesAgo, 503, redelivery).replace("pull_request", "projects_v2_item");
    }

    private static String attemptAt(long id, Instant at, boolean redelivery, int statusCode) {
        return """
                {"id":%d,"guid":"event","delivered_at":"%s","redelivery":%b,"status":"","status_code":%d,
                 "event":"pull_request","action":"opened"}""".formatted(id, at, redelivery, statusCode);
    }

    private static String attempt(long id, String guid, int minutesAgo, int statusCode, boolean redelivery) {
        return """
                {"id":%d,"guid":"%s","delivered_at":"%s","redelivery":%b,"status":"","status_code":%d,
                 "event":"pull_request","action":"opened"}""".formatted(id, guid, NOW.minus(Duration.ofMinutes(minutesAgo)), redelivery, statusCode);
    }
}

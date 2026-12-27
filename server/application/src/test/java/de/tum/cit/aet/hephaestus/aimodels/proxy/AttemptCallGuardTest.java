package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.model.AttemptWork;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewSpend;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.reviews.call.ReviewCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class AttemptCallGuardTest extends BaseUnitTest {
    private static final UUID LEASE = UUID.fromString("fafb277e-9c90-58ff-9167-1f1b3b0dce88");

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final ScanBudget budget = mock(ScanBudget.class);
    /** The lease row as the database holds it: one call at a time, whichever replica asks. */
    private final AtomicReference<@Nullable UUID> leaseRow = new AtomicReference<>();

    private final RunModelUsage usage = mock(RunModelUsage.class);
    private final MentorCallSources mentorCalls = mock(MentorCallSources.class);
    private long calls;
    private long outputTokens;
    private long inputTokens;
    private final JsonMapper mapper = new JsonMapper();
    private final ReviewJob job = RuntimeReviewTestData.job();
    private ReviewSnapshot scan;
    private static final PracticeReviewProperties PRACTICE_REVIEW =
            new PracticeReviewProperties(5, null, 36, 48_000, 342_000, Duration.ofMinutes(10));
    private final AttemptCallGuard guard = new AttemptCallGuard(
            CallOwnerFixtures.owners(
                    ReviewCallFixtures.limits(
                            jobs,
                            runs,
                            reviews,
                            budget,
                            new GatewayLimits(10000, 120, 1000),
                            PRACTICE_REVIEW,
                            usage,
                            leaseRow),
                    MentorCallFixtures.calls(
                            mentorCalls,
                            mock(MentorDispatchFence.class),
                            mock(RunModelRoutes.class),
                            mock(RunModelAdmission.class),
                            mock(TeamAiReviewCheck.class),
                            reviews,
                            usage)),
            mapper);

    private ProxyRouting route() {
        return route(Instant.now().plusSeconds(60));
    }

    private ProxyRouting route(Instant workDeadline) {
        return new ProxyRouting(
                "job",
                "openai-completions",
                "https://model.example",
                UsageFundingSource.INSTANCE,
                1L,
                1L,
                1L,
                new ProxyRouting.BilledAttempt(UsageSourceType.REVIEW_JOB, job.getId(), 0, LEASE),
                workDeadline,
                100L);
    }

    @Test
    void shouldStopWaitingForTheAttemptsPreviousCallAtTheWorkDeadlineWithoutTakingItsLease() throws Exception {
        byte[] body = "{\"max_tokens\":10}".getBytes(StandardCharsets.UTF_8);
        var executor = Executors.newSingleThreadExecutor();
        try (var held = acquire(route(), body).orElseThrow()) {
            assertThat(held).isNotNull();
            // The waiting call runs on a thread of its own, as a call that reached another replica would.
            Future<?> waiting =
                    executor.submit(() -> acquire(route(Instant.now().plusSeconds(1)), body));

            assertThatThrownBy(() -> waiting.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ResponseStatusException.class)
                    .cause()
                    .satisfies(failure -> {
                        var refusal = (ResponseStatusException) failure;
                        assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                        assertThat(refusal.getReason()).isEqualTo(LlmProxyService.WORK_TIME_OVER);
                    });
        } finally {
            executor.shutdownNow();
        }
        // The refused waiter took no lease and released none: after its holder released it, the next call of the
        // attempt gets the lease at once.
        var next = Executors.newSingleThreadExecutor();
        try {
            assertThat(next.submit(() -> {
                                try (var lease = acquire(route(), body).orElseThrow()) {
                                    return lease != null;
                                }
                            })
                            .get(10, TimeUnit.SECONDS))
                    .isTrue();
        } finally {
            next.shutdownNow();
        }
    }

    @Test
    void shouldRefuseAWaitingCallThatIsInterruptedAndKeepItsInterrupt() throws Exception {
        byte[] body = "{\"max_tokens\":10}".getBytes(StandardCharsets.UTF_8);
        var executor = Executors.newSingleThreadExecutor();
        try (var held = acquire(route(), body).orElseThrow()) {
            assertThat(held).isNotNull();
            var interrupted = new CompletableFuture<Boolean>();
            Future<?> waiting = executor.submit(() -> {
                Thread.currentThread().interrupt();
                try {
                    acquire(route(), body);
                    interrupted.complete(false);
                } catch (ResponseStatusException refusal) {
                    interrupted.complete(refusal.getStatusCode() == HttpStatus.FORBIDDEN
                            && Thread.currentThread().isInterrupted()
                            && refusal.getCause() instanceof AttemptCallLimits.Refused refused
                            && refused.getCause() instanceof InterruptedException);
                }
            });
            waiting.get(10, TimeUnit.SECONDS);
            assertThat(interrupted.get()).isTrue();
        } finally {
            executor.shutdownNow();
        }
    }

    @BeforeEach
    void setup() {
        lenient().when(budget.callCap(ArgumentMatchers.anyInt())).thenReturn(36L);
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setRunId(LEASE);
        var price = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE,
                UsagePricingState.PRICED,
                1L,
                null,
                BigDecimal.ONE,
                BigDecimal.ONE,
                null,
                null);
        job.setConfigSnapshot(mapper.valueToTree(new ConfigSnapshot(
                ConfigSnapshot.SCHEMA_VERSION,
                new de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel(
                        LlmApiProtocol.parse("openai-completions").orElseThrow(),
                        "https://model.example",
                        "test",
                        UsageFundingSource.INSTANCE,
                        1L,
                        1L,
                        null,
                        DataHandlingTier.IN_HOUSE,
                        null,
                        price,
                        false),
                1000,
                100,
                60)));
        when(jobs.findCall(job.getId(), 1L)).thenAnswer(read -> Optional.of(RuntimeJobTestData.call(job)));
        // The database answers from the run: a replaced attempt or another run holds no live lease.
        when(runs.isCurrent(any(AgentRunRef.class), anyInt()))
                .thenAnswer(call -> ReviewRunKind.epoch(job.getAttempt()) == (int) call.getArgument(1)
                        && call.<AgentRunRef>getArgument(0).id().equals(job.getRunId()));
        var old = RuntimeReviewTestData.assignment(null, null).practice();
        var model = new FrozenModel(
                "instance:1",
                "openai-completions",
                "test",
                null,
                Map.of("contextWindow", mapper.valueToTree(1000), "maxOutputTokens", mapper.valueToTree(100)));
        var pinned = new PinnedPractice(
                old.practiceId(),
                old.practiceVersionId(),
                old.definition(),
                old.reviewDigest(),
                new ReviewMethod(1, "b".repeat(64), List.of(new BoundModelSlot("review", ModelKind.CHAT, model))),
                PracticeLevel.MEMBER);
        scan = new ReviewSnapshot(
                job.getReviewId(),
                1,
                RuntimeReviewTestData.ITEM,
                ReviewKind.SCAN,
                new ItemVersion("test:1", null),
                ReviewOrigin.REQUEST,
                1,
                List.of(pinned));
        when(reviews.find(1, job.getReviewId())).thenReturn(Optional.of(scan));
        lenient().when(reviews.budgetUsd(1, job.getReviewId())).thenReturn(Optional.of(BigDecimal.ONE));
        lenient().when(budget.spent(1, job.getReviewId())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        lenient()
                .when(usage.reviewAttemptWork(anyLong(), any(), anyInt()))
                .thenAnswer(invocation -> new AttemptWork(calls, inputTokens, outputTokens));
    }

    /** A call that names no practice. */
    private Optional<AttemptCallLimits.Hold> acquire(ProxyRouting route, byte[] body) {
        return guard.acquire(route, body, null);
    }

    private void refused(String json) {
        assertThatThrownBy(() -> acquire(route(), json.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED));
    }

    @Test
    void permitsBoundedTextAndReleasesItsLease() {
        try (var lease = acquire(route(), "{\"max_tokens\":10}".getBytes(StandardCharsets.UTF_8))
                .orElseThrow()) {
            assertThat(lease).isNotNull();
        }
        try (var lease = acquire(route(), "{\"max_tokens\":10}".getBytes(StandardCharsets.UTF_8))
                .orElseThrow()) {
            assertThat(lease).isNotNull();
        }
    }

    /** An earlier call whose usage was not measured counts at its upper bound and blocks no later call. */
    @Test
    void permitsTheNextCallWithinTheCapWhenEarlierCallsCountAtTheirUpperBound() {
        byte[] body = "{\"max_tokens\":10}".getBytes(StandardCharsets.UTF_8);
        when(budget.spent(1, job.getReviewId())).thenReturn(new ReviewSpend(new BigDecimal("0.999000"), true));
        try (var lease = acquire(route(), body).orElseThrow()) {
            assertThat(lease).isNotNull();
        }

        // The next call's own bound, 17 bytes and 10 output tokens at $1 per 1M, must fit as well.
        when(budget.spent(1, job.getReviewId())).thenReturn(new ReviewSpend(new BigDecimal("0.999974"), true));
        refused("{\"max_tokens\":10}");
    }

    @Test
    void refusesTheNextCallAfterTheCapIsSpent() {
        when(budget.spent(1, job.getReviewId())).thenReturn(new ReviewSpend(BigDecimal.ONE, true));
        refused("{\"max_tokens\":10}");
    }

    @Test
    void refusesUnverifiableSpend() {
        when(budget.spent(1, job.getReviewId())).thenReturn(new ReviewSpend(BigDecimal.ZERO, false));
        refused("{}");
    }

    @Test
    void shouldCountTheAttemptsCallsWithoutUsageAgainstTheScanCallCap() {
        // Every call the attempt opened is a row, also one whose provider reported no usage.
        calls = 36;
        refused("{\"max_tokens\":10}");

        calls = 35;
        assertThat(acquire(route(), "{\"max_tokens\":10}".getBytes(StandardCharsets.UTF_8)))
                .isPresent()
                .get()
                .satisfies(AttemptCallLimits.Hold::close);
    }

    /** A request above the frozen limit is forwarded clamped to it, so its bound is the frozen limit's. */
    @Test
    void boundsAnOutputAboveTheFrozenLimitAtTheFrozenLimit() {
        byte[] body = "{\"max_tokens\":16384}".getBytes(StandardCharsets.UTF_8);
        // 20 bytes and 100 output tokens at $1 per 1M: 0.000120.
        when(budget.spent(1, job.getReviewId())).thenReturn(new ReviewSpend(new BigDecimal("0.999880"), true));
        try (var lease = acquire(route(), body).orElseThrow()) {
            assertThat(lease).isNotNull();
        }

        when(budget.spent(1, job.getReviewId())).thenReturn(new ReviewSpend(new BigDecimal("0.999881"), true));
        refused("{\"max_tokens\":16384}");
    }

    @Test
    void refusesAnOutputLimitThatIsNotAPositiveWholeNumber() {
        refused("{\"max_tokens\":0}");
        refused("{\"max_tokens\":1.5}");
    }

    @Test
    void refusesMultimediaWhoseCostCannotBeBoundedByTextBytes() {
        refused(
                "{\"messages\":[{\"content\":[{\"type\":\"image_url\",\"image_url\":{\"url\":\"https://example.org/image\"}}]}]}");
    }

    @Test
    void refusesAReplacedAttempt() {
        RuntimeJobTestData.attempt(job, 1);
        refused("{}");
    }

    /** The same review, on one item instead of a scan: no scan budget, only the attempt's work bound. */
    private void ordinaryReview() {
        ordinaryReview(scan.item());
    }

    private void ordinaryReview(ItemRef item) {
        when(reviews.find(1, job.getReviewId()))
                .thenReturn(Optional.of(new ReviewSnapshot(
                        scan.id(),
                        scan.workspaceId(),
                        item,
                        ReviewKind.ITEM,
                        scan.version(),
                        scan.origin(),
                        scan.rolloutRevision(),
                        scan.practices(),
                        scan.invocations(),
                        scan.eventId(),
                        scan.evidenceExpiresAt())));
    }

    @Test
    void shouldRefuseOnlyTheCallThatNamesAPracticeWithoutAModel() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        var practice = scan.practices().getFirst();
        ordinaryReview();
        assertThat(guard.acquire(route(), body, practice.practiceId()))
                .as("its method has the review model")
                .containsSame(AttemptCallLimits.Hold.NONE);

        practices(withoutModel(practice, practice.practiceId()));
        ordinaryReview();

        assertThatThrownBy(() -> guard.acquire(route(), body, practice.practiceId()))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> {
                    assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(failure.getReason()).isEqualTo(AttemptCallGuard.PRACTICE_WITHOUT_MODEL);
                });
        // The composer names no practice, and a name that the review does not have refuses nothing.
        assertThat(acquire(route(), body)).containsSame(AttemptCallLimits.Hold.NONE);
        assertThat(guard.acquire(route(), body, practice.practiceId() + 1)).containsSame(AttemptCallLimits.Hold.NONE);
    }

    @Test
    void shouldBoundAScanCallByThePinnedModelWhenItsFirstPracticeHasNone() {
        var practice = scan.practices().getFirst();
        var first = withoutModel(practice, practice.practiceId() - 1);
        practices(first, practice);
        when(reviews.find(1, job.getReviewId())).thenReturn(Optional.of(scan));
        var assigned = job.getInput().assignments().getFirst();
        job.setInput(new ReviewJobInput(
                assigned.itemId(),
                List.of(new ReviewAssignmentId(assigned.reviewId(), first.practiceId(), assigned.itemId()), assigned)));

        assertThat(acquire(route(), "{\"max_tokens\":10}".getBytes(StandardCharsets.UTF_8)))
                .get()
                .satisfies(AttemptCallLimits.Hold::close);
    }

    private static PinnedPractice withoutModel(PinnedPractice practice, long id) {
        return new PinnedPractice(
                id,
                practice.practiceVersionId(),
                practice.definition(),
                practice.reviewDigest(),
                new ReviewMethod(1, "b".repeat(64), List.of()),
                practice.level());
    }

    private void practices(PinnedPractice... practices) {
        scan = new ReviewSnapshot(
                scan.id(),
                scan.workspaceId(),
                scan.item(),
                scan.kind(),
                scan.version(),
                scan.origin(),
                scan.rolloutRevision(),
                List.of(practices));
    }

    private long loopCalls() {
        return (long) job.getInput().assignments().size() * PRACTICE_REVIEW.practiceModelCalls();
    }

    private long loopOutputTokens() {
        return (long) job.getInput().assignments().size() * PRACTICE_REVIEW.practiceOutputTokens();
    }

    private long loopInputTokens() {
        return (long) job.getInput().assignments().size() * PRACTICE_REVIEW.practiceInputTokens();
    }

    private void refusedForWork(ProxyRouting route) {
        assertThatThrownBy(() -> acquire(route, "{}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> {
                    assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(failure.getReason()).isEqualTo(AttemptCallGuard.ATTEMPT_WORK_SPENT);
                });
    }

    @Test
    void shouldServeAReviewThatStaysWithinTwiceWhatItsLoopMaySpend() {
        ordinaryReview();
        calls = ReviewCallFixtures.WORK_MARGIN * loopCalls() - 1;
        outputTokens = ReviewCallFixtures.WORK_MARGIN * loopOutputTokens() - 1;
        inputTokens = ReviewCallFixtures.WORK_MARGIN * loopInputTokens() - 1;

        assertThat(acquire(route(), "{}".getBytes(StandardCharsets.UTF_8))).containsSame(AttemptCallLimits.Hold.NONE);
    }

    @Test
    void shouldRefuseADirectCallPastTwiceTheCallsOrTokensThatTheLoopMaySpend() {
        ordinaryReview();
        calls = ReviewCallFixtures.WORK_MARGIN * loopCalls();
        refusedForWork(route());

        calls = 0;
        outputTokens = ReviewCallFixtures.WORK_MARGIN * loopOutputTokens();
        refusedForWork(route());

        outputTokens = 0;
        inputTokens = ReviewCallFixtures.WORK_MARGIN * loopInputTokens();
        refusedForWork(route());
    }

    @Test
    void shouldCountTheBudgetOfEachPassInTheWorkBoundOfATeamsReview() {
        ordinaryReview(new ItemRef(1, 7, new ItemKind("team.board"), 9L, null, null));
        int bound = ReviewCallFixtures.WORK_MARGIN * ReviewCallFixtures.TEAM_PASSES;
        calls = bound * loopCalls() - 1;
        outputTokens = bound * loopOutputTokens() - 1;
        inputTokens = bound * loopInputTokens() - 1;

        assertThat(acquire(route(), "{}".getBytes(StandardCharsets.UTF_8))).containsSame(AttemptCallLimits.Hold.NONE);

        calls = bound * loopCalls();
        refusedForWork(route());
    }

    private static final UUID MENTOR_ATTEMPT = UUID.fromString("2d0b4f8e-5a3c-4f3b-9a51-0c7d6e9f1b22");

    /** A mentor attempt's call at lease epoch 2, billed to the attempt in workspace 1. */
    private ProxyRouting mentorRoute() {
        return new ProxyRouting(
                "mentor-attempt:" + MENTOR_ATTEMPT,
                "openai-completions",
                "",
                UsageFundingSource.WORKSPACE,
                1L,
                1L,
                1L,
                new ProxyRouting.BilledAttempt(UsageSourceType.MENTOR_ATTEMPT, MENTOR_ATTEMPT, 2, null, 1L),
                Instant.now().plusSeconds(60),
                100L);
    }

    /** The attempt answers this test's review, a person's own, in the call's workspace. */
    private void mentorAnswers(long workspace, long callsAtEpoch) {
        when(mentorCalls.source(MENTOR_ATTEMPT, 2))
                .thenReturn(Optional.of(new MentorCallSources.Source.Personal(7L, workspace, job.getReviewId())));
        lenient().when(usage.mentorAttemptCalls(1L, MENTOR_ATTEMPT, 2)).thenReturn(callsAtEpoch);
    }

    private void teamMentorAnswers(long callsAtEpoch) {
        when(mentorCalls.source(MENTOR_ATTEMPT, 2))
                .thenReturn(Optional.of(new MentorCallSources.Source.Team(1L, UUID.randomUUID(), job.getReviewId())));
        lenient().when(usage.mentorAttemptCalls(1L, MENTOR_ATTEMPT, 2)).thenReturn(callsAtEpoch);
    }

    private void mentorRefused(HttpStatus status) {
        assertThatThrownBy(() -> acquire(mentorRoute(), "{}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(status));
    }

    /**
     * A mentor attempt has no review job: its call is budgeted on the review its attempt answers, and is served while
     * the epoch's calls stay within what its runner can make.
     */
    @Test
    void shouldServeAMentorCallOnItsOwnReviewWithoutAReviewJob() {
        ordinaryReview();
        mentorAnswers(1L, MentorCallFixtures.CALLS_PER_EPOCH - 1);

        assertThat(acquire(mentorRoute(), "{}".getBytes(StandardCharsets.UTF_8)))
                .containsSame(AttemptCallLimits.Hold.NONE);
        verify(jobs, never()).findCall(any(), anyLong());
    }

    /** A person's lean call after a cut answer is served while the epoch holds the first call and one retried call. */
    @Test
    void shouldServeAPersonsLeanCallAfterTwoCallsOfItsEpoch() {
        ordinaryReview();
        mentorAnswers(1L, 2);

        assertThat(acquire(mentorRoute(), "{}".getBytes(StandardCharsets.UTF_8)))
                .containsSame(AttemptCallLimits.Hold.NONE);
    }

    @Test
    void shouldRefuseAPersonsCallAfterTheLastOneOfItsEpoch() {
        ordinaryReview();
        mentorAnswers(1L, MentorCallFixtures.CALLS_PER_EPOCH);

        assertThatThrownBy(() -> acquire(mentorRoute(), "{}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> {
                    assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(failure.getReason()).isEqualTo(AttemptCallGuard.ATTEMPT_WORK_SPENT);
                });
    }

    /** A mentor call that answers no item review of its own workspace is refused before anything else. */
    @Test
    void shouldRefuseAMentorCallThatAnswersNoReviewOfItsWorkspace() {
        ordinaryReview();
        mentorAnswers(2L, 0);
        mentorRefused(HttpStatus.PAYMENT_REQUIRED);

        mentorAnswers(1L, 0);
        when(reviews.find(1, job.getReviewId())).thenReturn(Optional.of(scan));
        mentorRefused(HttpStatus.PAYMENT_REQUIRED);

        when(reviews.find(1, job.getReviewId())).thenReturn(Optional.empty());
        mentorRefused(HttpStatus.PAYMENT_REQUIRED);
    }

    /** A lapsed lease is left to the ownership check, which names it. */
    @Test
    void shouldLeaveALapsedMentorAttemptToTheRefusalThatNamesIt() {
        when(mentorCalls.source(MENTOR_ATTEMPT, 2)).thenReturn(Optional.empty());
        assertThat(acquire(mentorRoute(), "{}".getBytes(StandardCharsets.UTF_8)))
                .containsSame(AttemptCallLimits.Hold.NONE);
        verify(jobs, never()).findCall(any(), anyLong());
    }

    /** A team's epoch asks at most twice, so its calls are served within twice that, and no further. */
    @Test
    void shouldHoldATeamMentorAttemptToTwiceTheCallsOfItsEpoch() {
        ordinaryReview();
        int bound = MentorCallFixtures.WORK_MARGIN * MentorCallFixtures.TEAM_CALLS_PER_EPOCH;
        teamMentorAnswers(bound - 1);
        assertThat(acquire(mentorRoute(), "{}".getBytes(StandardCharsets.UTF_8)))
                .containsSame(AttemptCallLimits.Hold.NONE);

        teamMentorAnswers(bound);
        mentorRefused(HttpStatus.FORBIDDEN);
    }
}

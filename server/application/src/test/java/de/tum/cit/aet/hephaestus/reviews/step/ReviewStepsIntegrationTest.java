package de.tum.cit.aet.hephaestus.reviews.step;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.PracticeSession;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedCopies;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxReviewClaims;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobOutputs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The steps of a running review over the rows that they rest on, and beside the writers of these rows. */
class ReviewStepsIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String PRACTICE = "names-goal";
    private static final String INSERT = "INSERT INTO review_step";

    /** The claim has no right to go on, by the run, the job or the rule. */
    private static final String ENDED = ProxyAttempt.ATTEMPT_ENDED;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ReviewSteps steps;

    @Autowired
    private ReviewStepQuery query;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private WorkflowVersionService packages;

    @Autowired
    private PracticeWorkflows workflows;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private ReviewJobLifecycleService lifecycle;

    @Autowired
    private ReviewRunKind reviewRuns;

    @Autowired
    private ReviewJobOutputs outputs;

    @Autowired
    private EvidenceFolderPersonDataCatalog copies;

    @Autowired
    private EvidenceCaptures captures;

    @Autowired
    private AttemptInputs inputs;

    @Autowired
    private ReviewCompositionContinuation continuation;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private LlmUsageRecorder usage;

    @Autowired
    private ReviewMemberAiPolicy policy;

    @Autowired
    private ReviewJobCompletionService settlement;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private ReviewIntegrationData.Scenario scenario;
    private ReviewAdmissionData.Pending review;
    private long workspace;

    /** The package that the practice of the review names. */
    private PinnedWorkflow practice;

    /** The version of that practice which names the package. */
    private long practiceVersion;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        practiceVersion = version(scenario, "steps", "export {};\n");
        practice = pinned(workspace, practiceVersion);
        review = running(scenario);
        copy(review, "COMPLETE");
    }

    @Test
    void shouldStoreOneSuccessWhenTwoServersBeginOnePath() {
        var both = meetings.meet(
                Tx.stopping(() -> steps.begin(fence(), step("judge")), INSERT),
                Tx.running(() -> answer(() -> steps.begin(fence(), step("judge")))));

        assertThat(both.secondWaited()).isTrue();
        assertThat(both.second()).as("it calls again").isEqualTo("CONTEXT_BUSY");
        assertThat(steps.begin(fence(), step("judge"))).isEqualTo(both.first());

        var id = both.first().stepId();
        steps.succeed(fence(), id, json("{\"a\":1}"));
        assertThat(answer(() -> succeed(id, "{\"a\":1}")))
                .as("the answer was lost")
                .isEqualTo("ok");
        assertThat(answer(() -> succeed(id, "{\"a\":2}"))).isEqualTo("STEP_REFUSED");
        assertThat(steps.begin(fence(), step("judge"))).isEqualTo(new ReviewSteps.Begun(id, json("{\"a\":1}")));
        assertThat(rows()).containsExactly("judge/SUCCEEDED");
    }

    /** The program stood in its third step when its server was lost. */
    @Test
    void shouldPayForNoFinishedModelStepAgainAfterALostServer() {
        var lost = fence();
        done("read", "[\"a\",\"b\"]");
        done("judge", "\"yes\"");
        var open = steps.begin(lost, step("other"));
        double interrupted = interrupted();

        RuntimeJobTestData.reclaim(jdbc, job());

        assertThat(answer(() -> steps.begin(lost, step("judge")))).isEqualTo(ENDED);
        assertThat(answer(() -> steps.succeed(lost, open.stepId(), json("1")))).isEqualTo(ENDED);
        assertThat(answer(() -> steps.begin(fence(), step("judge"))))
                .as("the new claim has not opened the run")
                .isEqualTo("STEP_REFUSED");
        run();
        assertThat(steps.begin(fence(), step("judge")).output()).isEqualTo(json("\"yes\""));
        assertThat(steps.begin(fence(), step("read")).output())
                .as("a read runs again")
                .isNull();
        assertThat(answer(() -> steps.succeed(fence(), open.stepId(), json("1"))))
                .as("a step that only the lost claim began")
                .isEqualTo("STEP_REFUSED");
        assertThat(steps.begin(fence(), step("other"))).isEqualTo(open);
        assertThat(rows()).containsExactly("judge/SUCCEEDED", "other/RUNNING", "read/RUNNING");
        assertThat(interrupted()).isEqualTo(interrupted + 1);
    }

    @Test
    void shouldRetryOnlyTheStepWhoseCallWasLost() {
        var lost = steps.begin(fence(), step("judge"));
        var first = call(lost);
        var known = call(steps.begin(fence(), step("other")));
        // The current holder can repeat begin while its call is still open.
        assertThat(steps.begin(fence(), step("judge"))).isEqualTo(lost);
        loseClaim();
        measure(known);

        done("judge", "1");
        done("other", "2");
        assertThat(rows()).containsExactly("judge/SUCCEEDED", "other/SUCCEEDED");
        assertThat(lostCalls("judge")).isEqualTo(1);
        assertThat(lostCalls("other")).isZero();
        assertThat(charge(first)).isEqualByComparingTo("1");
        assertThat(charge(known)).isEqualByComparingTo("0.000050");
    }

    @Test
    void shouldEndAfterTwoLostCallsAndCorrectOnlyTheLateOne() {
        var first = call(steps.begin(fence(), step("judge")));
        loseClaim();
        var second = call(steps.begin(fence(), step("judge")));
        loseClaim();

        assertThat(answer(() -> steps.begin(fence(), step("judge")))).isEqualTo("CALL_UNKNOWN");
        assertThat(answer(() -> steps.begin(fence(), changed("judge"))))
                .as("another input gets no more tries")
                .isEqualTo("CALL_UNKNOWN");
        assertThat(view("judge").reason()).isEqualTo(ReviewStepReason.CALL_UNKNOWN);
        assertThat(charge(first)).isEqualByComparingTo("1");
        assertThat(charge(second)).isEqualByComparingTo("1");
        measure(first);
        assertThat(charge(first)).isEqualByComparingTo("0.000050");
        assertThat(charge(second)).isEqualByComparingTo("1");
        assertThat(answer(() -> steps.begin(fence(), step("judge")))).isEqualTo("CALL_UNKNOWN");
        assertThat(rows()).containsExactly("judge/FAILED");

        copy(review, "COMPLETE");
        done("judge", "1");
        assertThat(lostCalls("judge")).as("the count is of one copy").isZero();
    }

    @Test
    void shouldCountCallsThatAreStillOpenWhenTheNextClaimBegins() {
        for (int attempt = 0; attempt < 2; attempt++) {
            call(steps.begin(fence(), step("judge")));
            // Replace the claim without settling its open call.
            RuntimeJobTestData.reclaim(jdbc, job());
            run();
        }
        assertThat(answer(() -> steps.begin(fence(), step("judge")))).isEqualTo("CALL_UNKNOWN");
        assertThat(rows()).containsExactly("judge/FAILED");
    }

    @Test
    void shouldCountACallThatEndedWithoutUsageBeforeItsClaimWasLost() {
        var started = steps.begin(fence(), step("judge"));
        var id = call(started);
        transactions.executeWithoutResult(
                status -> assertThat(usage.complete(id, workspace, null)).isTrue());
        assertThat(answer(() -> steps.fail(fence(), started.stepId(), ReviewStepReason.CALL_UNKNOWN, null)))
                .isEqualTo("STEP_REFUSED");
        loseClaim();
        done("judge", "1");
        assertThat(lostCalls("judge")).isEqualTo(1);
    }

    private int lostCalls(String path) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT lost_calls FROM review_step WHERE job_id=? AND path=?",
                Integer.class,
                review.jobId(),
                root() + "/" + path));
    }

    private UUID call(ReviewSteps.Begun step) {
        var lease = fence();
        var price = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE,
                UsagePricingState.PRICED,
                null,
                null,
                BigDecimal.ONE,
                BigDecimal.ONE,
                BigDecimal.ZERO,
                BigDecimal.ZERO);
        var request = new LlmUsageRecorder.OpenCall(
                workspace,
                lease.runId(),
                lease.epoch(),
                "PRACTICE_REVIEW",
                UsageSourceType.REVIEW_JOB,
                review.jobId(),
                job().getAttempt(),
                reviewId(),
                ModelKind.CHAT,
                new PracticeSession(step.stepId(), invocation().practiceIds().getFirst()),
                "model",
                price,
                BigDecimal.ONE);
        return Objects.requireNonNull(transactions.execute(status -> usage.open(request)));
    }

    private void loseClaim() {
        var lost = fence();
        var current = job();
        transactions.executeWithoutResult(status -> {
            assertThat(agentRuns.requeue(lost, AgentRuns.Charge.SPEND, Duration.ZERO, null))
                    .isTrue();
            RuntimeJobTestData.reclaim(jdbc, current);
        });
        run();
    }

    private void measure(UUID id) {
        transactions.executeWithoutResult(
                status -> assertThat(usage.complete(id, workspace, new LlmUsageRecorder.CallUsage(40, 10, 0, 0, 0, 0)))
                        .isTrue());
    }

    private BigDecimal charge(UUID id) {
        return Objects.requireNonNull(owner.queryForObject("""
                SELECT c.confirmed + c.bounded FROM llm_usage_event e CROSS JOIN LATERAL llm_charge(e) c
                WHERE e.workspace_id=? AND e.id=?
                """, BigDecimal.class, workspace, id));
    }

    /** The text of a refused name is stored nowhere. */
    @Test
    void shouldStoreNoStepThatTheRunOfThePackageCannotHave() {
        var read = step("read");
        for (var refused : List.of(
                step("a-word-from-the-work"),
                step("read/a-word-from-the-work"),
                step(ReviewStepKind.WORKFLOW, "read"),
                step(ReviewStepKind.AGENT, "read"),
                new ReviewSteps.Begin(read.path(), read.kind(), "c".repeat(64), read.inputDigest(), null),
                new ReviewSteps.Begin(
                        ReviewStepPath.parse("read").orElseThrow(),
                        read.kind(),
                        read.workflowDigest(),
                        read.inputDigest(),
                        null)))
            assertThat(answer(() -> steps.begin(fence(), refused)))
                    .as(refused.path().value())
                    .isEqualTo("STEP_REFUSED");
        done("read", "1");
        assertThat(rows()).containsExactly("read/SUCCEEDED");
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM review_step WHERE job_id=?", Integer.class, review.jobId()))
                .as("the run and its step")
                .isEqualTo(2);

        owner.update("UPDATE review SET checks=checks-'invocations' WHERE id=?", reviewId());
        assertThat(answer(() -> steps.begin(fence(), step("judge"))))
                .as("a review without a package")
                .isEqualTo("STEP_REFUSED");
    }

    private enum End {
        CANCELLED,
        SEALED,
        ERASED,
        REFUSED
    }

    @ParameterizedTest
    @EnumSource(End.class)
    void shouldStoreNothingAfterTheEndOfTheAttempt(End end) {
        done("read", "1");
        var open = steps.begin(fence(), step("judge"));
        var last = fence();
        switch (end) {
            case CANCELLED -> lifecycle.cancel(workspace, review.jobId());
            case SEALED -> seal();
            case ERASED -> jdbc.update("UPDATE person_evidence_copy SET state='ERASED' WHERE job_id=?", review.jobId());
            case REFUSED ->
                jdbc.update(
                        "UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id=?",
                        scenario.account().getId());
        }

        assertThat(answer(() -> steps.succeed(last, open.stepId(), json("1")))).isEqualTo(ENDED);
        assertThat(answer(() -> steps.fail(last, open.stepId(), ReviewStepReason.TIMED_OUT, null)))
                .isEqualTo(ENDED);
        assertThat(answer(() -> steps.begin(last, step("next")))).isEqualTo(ENDED);
        assertThat(rows()).containsExactly("judge/RUNNING", "read/SUCCEEDED");
        assertThat(view("judge").state())
                .isEqualTo(
                        end == End.CANCELLED
                                ? ReviewStepView.State.CANCELLED
                                : end == End.ERASED ? ReviewStepView.State.RUNNING : ReviewStepView.State.INTERRUPTED);
        assertThat(contents())
                .as("a review that may no longer go on loses them")
                .isEqualTo(end == End.REFUSED ? 0 : 1);
    }

    @Test
    void shouldNotMixTheStepsOfTwoCopiesOfTheWork() {
        done("judge", "1");
        copy(review, "COMPLETE");

        var second = steps.begin(fence(), step("judge"));
        assertThat(second.output()).isNull();
        succeed(second.stepId(), "2");
        assertThat(steps.begin(fence(), step("judge")).output()).isEqualTo(json("2"));
        assertThat(rows()).containsExactly("judge/SUCCEEDED");
    }

    @ParameterizedTest(name = "succeeded: {0}")
    @ValueSource(booleans = {true, false})
    void shouldRunAModelStepAgainWhenTheNextClaimHasAnotherInput(boolean succeeded) {
        var begun = steps.begin(fence(), step("judge"));
        if (succeeded) succeed(begun.stepId(), "1");
        assertThat(answer(() -> steps.begin(fence(), changed("judge"))))
                .as("one claim has one input")
                .isEqualTo("STEP_REFUSED");
        RuntimeJobTestData.reclaim(jdbc, job());
        run();

        var again = steps.begin(fence(), changed("judge"));
        assertThat(again.output()).isNull();
        succeed(again.stepId(), "2");
        assertThat(steps.begin(fence(), changed("judge")).output()).isEqualTo(json("2"));
    }

    private ReviewSteps.Begin changed(String path) {
        var step = step(path);
        return new ReviewSteps.Begin(step.path(), step.kind(), step.workflowDigest(), "d".repeat(64), null);
    }

    @Test
    void shouldNotReachTheStepsOfAnotherWorkspace() {
        done("read", "1");
        var open = steps.begin(fence(), step("judge"));
        var mine = review;
        var other = data.inAnotherWorkspace(scenario);
        long otherWorkspace = Objects.requireNonNull(other.workspace().getId());
        practice = pinned(otherWorkspace, version(other, "steps", "export {};\n"));
        review = running(other);
        copy(review, "COMPLETE");

        assertThat(answer(() -> steps.succeed(fence(), open.stepId(), json("1"))))
                .isEqualTo("STEP_REFUSED");
        assertThat(steps.begin(fence(), step("read")).output()).isNull();
        UUID theirs = mine.review().getId();
        assertThat(query.ofReview(otherWorkspace, theirs)).isEmpty();
        assertThat(query.one(otherWorkspace, theirs, open.stepId())).isEmpty();
        assertThat(query.ofReview(workspace, theirs))
                .extracting(ReviewStepView::name)
                .containsExactly("steps", "read", "judge");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_step WHERE job_id=?", Integer.class, mine.jobId()))
                .as("a connection without a workspace")
                .isZero();
        assertThat(transactions.<Long>execute(status -> jobs.clearSteps(otherWorkspace, new UUID[] {theirs})))
                .isZero();
    }

    @Test
    void shouldTakeOnlyTheReviewOrDecisionOfAPracticeForItsJobAndTheCopyThatTheJobHasNow() {
        String judge = "judge" + round(PRACTICE);
        done(judge, "1");
        done("other" + round("another-practice"), "1");
        done("list", "1");
        steps.begin(fence(), step("open" + round(PRACTICE)));
        var read = steps.begin(fence(), step(ReviewStepKind.READ, "read" + round(PRACTICE)));
        succeed(read.stepId(), "1");

        var decision = steps.begin(fence(), step(ReviewStepKind.CODE, "decide" + round(PRACTICE)));
        succeed(decision.stepId(), "{\"candidate\":{}}");
        var branch = steps.begin(fence(), step(ReviewStepKind.CODE, "branch" + round(PRACTICE)));
        succeed(branch.stepId(), "{\"choice\":true}");
        assertThat(checked("decide" + round(PRACTICE))).isTrue();
        assertThat(checked("branch" + round(PRACTICE))).isFalse();
        assertThat(checked(judge)).isTrue();
        assertThat(checked("open" + round(PRACTICE))).as("it still runs").isFalse();
        assertThat(checked("missing" + round(PRACTICE))).isFalse();
        assertThat(checked("other" + round("another-practice"))).isFalse();
        assertThat(checked("list")).as("a step of no practice").isFalse();
        assertThat(checked("read" + round(PRACTICE))).as("a read").isFalse();
        // It pins the version that the practice has before the next one.
        var elsewhere = running(data.onOtherWork(scenario));
        long another = version(scenario, "steps", "export const other = 1;\n");
        assertThat(query.checked(
                        job(),
                        new WorkflowInvocation(invocation().workflowId(), List.of(-1L)),
                        root() + "/" + judge,
                        practiceVersion))
                .as("another run of the package")
                .isFalse();
        assertThat(query.checked(job(), invocation(), root() + "/" + judge, another))
                .as("another version of the package")
                .isFalse();
        assertThat(query.checked(job(), invocation(), root() + "/" + judge, 0))
                .as("a version without a package")
                .isFalse();

        copy(review, "COMPLETE");
        assertThat(checked(judge)).as("another copy").isFalse();

        done(judge, "1");
        review = elsewhere;
        copy(review, "COMPLETE");
        assertThat(checked(judge)).as("another job").isFalse();
    }

    private boolean checked(String path) {
        return query.checked(job(), invocation(), root() + "/" + path, practiceVersion);
    }

    /** A success whose contents are gone is no empty output, and it is no error of the database. */
    @Test
    void shouldRunAModelStepAgainWhenItsOutputIsGone() {
        done("judge", "null");
        assertThat(steps.begin(fence(), step("judge")).output()).isEqualTo(json("null"));

        owner.update("UPDATE review_step SET content=NULL WHERE job_id=?", review.jobId());

        assertThat(view("judge").content()).isEqualTo(ReviewStepView.Content.EXPIRED);
        RuntimeJobTestData.reclaim(jdbc, job());
        run();
        done("judge", "1");
    }

    @Test
    void shouldLimitTheSizeOfAnOutput() {
        var open = steps.begin(fence(), step("judge"));
        String large = "\"" + "ä".repeat(ReviewStepLimits.OUTPUT_BYTES / 2) + "\"";
        assertThat(answer(() -> succeed(open.stepId(), large))).isEqualTo("LIMIT");
        assertThat(answer(() -> succeed(open.stepId(), "\"a\\u0000\""))).isEqualTo("INVALID_OUTPUT");
        steps.fail(fence(), open.stepId(), ReviewStepReason.LIMIT, "too large");
        assertThat(rows()).containsExactly("judge/FAILED");
    }

    @Test
    void shouldStartAStepAgainWhenTheJobHasNoRoomForAnotherOne() {
        var judge = steps.begin(fence(), step("judge"));
        steps.fail(fence(), judge.stepId(), ReviewStepReason.TIMED_OUT, null);
        // The run and its step are the other two.
        owner.update("""
                INSERT INTO review_step SELECT (jsonb_populate_record(s,
                  jsonb_build_object('id',gen_random_uuid(),'path',s.path||'-'||n))).*
                FROM review_step s, generate_series(1,?) n WHERE s.id=?
                """, ReviewStepLimits.JOB_ROWS - 2, judge.stepId());

        for (int claim = 0; claim < 3; claim++) {
            RuntimeJobTestData.reclaim(jdbc, job());
            run();
            assertThat(steps.begin(fence(), step("judge"))).isEqualTo(judge);
        }
        assertThat(answer(() -> steps.begin(fence(), step("next")))).isEqualTo("STEP_LIMIT");
        copy(review, "COMPLETE");
        assertThat(steps.begin(fence(), step("next")).output())
                .as("the limit is of one copy")
                .isNull();
    }

    @Test
    void shouldAcceptTheSameEndAgainWhenTheStepsHaveNoRoomLeft() {
        done("read", "1");
        var judge = steps.begin(fence(), step("judge"));
        succeed(judge.stepId(), "1");
        var open = steps.begin(fence(), step("open"));
        // One byte is left.
        owner.update(
                "UPDATE review_step SET content_bytes=?-(SELECT sum(content_bytes) FROM review_step WHERE job_id=?"
                        + " AND id<>?) WHERE id=?",
                ReviewStepLimits.JOB_BYTES - 1,
                review.jobId(),
                judge.stepId(),
                judge.stepId());

        assertThat(answer(() -> succeed(judge.stepId(), "1"))).isEqualTo("ok");
        assertThat(answer(() -> succeed(open.stepId(), "1"))).isEqualTo("LIMIT");
    }

    @Test
    void shouldKeepTheContentsOfAnEndedJobForTheirTimeAndOnlyWithACompleteReceipt() {
        done("read", "1");
        assertThat(outputs.reviewsHoldingOutput(workspace, reviewIds())).containsExactly(reviewId());
        expire(Instant.now().plusSeconds(60));
        assertThat(contents()).as("the job runs").isEqualTo(1);
        assertThat(outputs.clearSettled(workspace, reviewIds())).isZero();

        complete(Instant.now().minus(Duration.ofDays(2)));
        expire(Instant.now().minus(Duration.ofDays(14)));
        assertThat(contents()).as("two days after the end").isEqualTo(1);
        expire(Instant.now().minus(Duration.ofDays(1)));
        assertThat(contents()).as("after its time").isZero();
        assertThat(outputs.reviewsHoldingOutput(workspace, reviewIds())).isEmpty();
        assertThat(rows()).containsExactly("read/SUCCEEDED");
    }

    /** A paused workspace holds its jobs open without an end. */
    @Test
    void shouldClearTheContentsOfAJobThatWaitsLongerThanTheirTime() {
        done("read", "1");
        var last = fence();
        transactions.executeWithoutResult(
                status -> reviewRuns.requeue(review.jobId(), last, AgentRuns.Charge.FREE, Duration.ZERO, null));
        jdbc.update("UPDATE workspace SET status='SUSPENDED' WHERE id=?", workspace);
        jdbc.update("""
                UPDATE person_evidence_copy SET payload=jsonb_set(payload,'{copy,expiresAt}',to_jsonb(now())) WHERE job_id=?
                """, review.jobId());

        expire(Instant.now().minus(Duration.ofDays(14)));
        assertThat(contents()).as("before their time").isEqualTo(1);

        owner.update("UPDATE review_step SET started_at=started_at-interval '15 days' WHERE job_id=?", review.jobId());
        expire(Instant.now().minus(Duration.ofDays(14)));
        assertThat(contents()).isZero();
        assertThat(rows()).containsExactly("read/SUCCEEDED");
        assertThat(job().getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN", "ERASED"})
    void shouldClearTheContentsOfAnEndedJobWhosePeopleNoReceiptNames(String receipt) {
        done("read", "1");
        jdbc.update(
                receipt.equals("ERASED")
                        ? "UPDATE person_evidence_copy SET state='ERASED' WHERE job_id=?"
                        : "UPDATE person_evidence_copy SET payload=payload||'{\"dependencies\":\"UNKNOWN\"}' WHERE job_id=?",
                review.jobId());

        expire(Instant.now().minus(Duration.ofDays(14)));
        assertThat(contents()).as("the job runs").isEqualTo(1);

        complete(Instant.now());
        expire(Instant.now().minus(Duration.ofDays(14)));
        assertThat(contents()).isZero();
    }

    @Test
    void shouldClearTheContentsWithTheSourceOfAnEndedReview() {
        done("read", "1");
        complete(Instant.now());

        assertThat(outputs.clearSettled(workspace, reviewIds())).isPositive();

        assertThat(contents()).isZero();
        assertThat(rows()).containsExactly("read/SUCCEEDED");
    }

    @Test
    void shouldClearTheContentsOfAnOpenJobWithItsCapturedWorkButKeepThoseOfFinalResults() {
        done("read", "1");
        assertThat(clearStepsWithoutResult()).as("the run and its step").isEqualTo(2);
        assertThat(contents()).isZero();

        review = running(data.onOtherWork(scenario));
        copy(review, "COMPLETE");
        done("read", "1");
        seal();
        assertThat(clearStepsWithoutResult()).isZero();
        assertThat(contents()).isEqualTo(1);
    }

    private long clearStepsWithoutResult() {
        return Objects.requireNonNull(
                transactions.<Long>execute(status -> jobs.clearStepsWithoutResult(workspace, review.jobId())));
    }

    @Test
    void shouldKeepTheContentsOfTheCopyThatTheNextAttemptGoesOnWithAndNoOthers() throws Exception {
        done("judge", "1");
        RuntimeJobTestData.reclaim(jdbc, job());

        UUID copy = CapturedCopies.publish(captures, inputs, job(), Map.of());

        assertThat(contents()).isZero();
        run();
        done("judge", "2");
        RuntimeJobTestData.reclaim(jdbc, job());
        captures.adoptCopy(job(), copy, () -> CapturedCopies.noFiles().apply(copy), () -> {});
        run();
        assertThat(steps.begin(fence(), step("judge")).output()).isEqualTo(json("2"));
    }

    /** The composition of a sealed review reads another copy, and its steps are still there for readers. */
    @Test
    void shouldKeepTheContentsWhenTheCompositionPublishesItsCopy() throws Exception {
        RuntimeJobTestData.reclaim(jdbc, job());
        UUID copy = CapturedCopies.publish(captures, inputs, job(), Map.of());
        run();
        done("read", "1");
        seal();

        continuation.stageWithoutInputs(job()).close();

        assertThat(jdbc.queryForObject(
                        "SELECT evidence_copy_id FROM review_job WHERE id=?", UUID.class, review.jobId()))
                .isNotEqualTo(copy);
        assertThat(contents()).isEqualTo(1);
        expire(Instant.now().minus(Duration.ofDays(14)));
        assertThat(contents()).as("before their time").isEqualTo(1);
        complete(Instant.now());
        expire(Instant.now().minus(Duration.ofDays(14)));
        assertThat(contents()).as("the job ended").isEqualTo(1);
    }

    /** A sealed job has no end while its feedback waits, so the time counts from the start of the step. */
    @Test
    void shouldClearTheContentsOfASealedJobThatStaysOpenLongerThanTheirTime() {
        done("read", "1");
        seal();
        owner.update("UPDATE review_step SET started_at=started_at-interval '15 days' WHERE job_id=?", review.jobId());

        expire(Instant.now().minus(Duration.ofDays(14)));

        assertThat(contents()).isZero();
        assertThat(rows()).containsExactly("read/SUCCEEDED");
        assertThat(job().getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
    }

    /** The person chose no AI while the review waited for its next attempt. */
    @Test
    void shouldClearTheContentsWhenTheNextClaimCancelsTheReview() {
        done("read", "1");
        var last = fence();
        transactions.executeWithoutResult(
                status -> reviewRuns.requeue(review.jobId(), last, AgentRuns.Charge.FREE, Duration.ZERO, null));
        jdbc.update(
                "UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id=?",
                scenario.account().getId());
        var claims = SandboxReviewClaims.claimService(context, policy);
        String subject = Objects.requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id=?", String.class, last.runId()));

        var claimed = transactions.execute(status -> claims.claimLeased(agentRuns
                .claimSubject(workspace, subject, Set.of(AgentRunKind.REVIEW))
                .orElseThrow()
                .fence()));
        assertThat(claimed).isEmpty();
        assertThat(job().getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
        settlement.tick();

        assertThat(contents()).isZero();
        assertThat(rows()).containsExactly("read/SUCCEEDED");
    }

    @Test
    void shouldEraseTheStepsOfAPersonTwoDaysAfterTheSeal() {
        done("read", "\"a quote of the person\"");
        var person = namedByTheCopies();
        complete(Instant.now().minus(Duration.ofDays(2)));
        jdbc.update("DELETE FROM review_attempt_input WHERE job_id=?", review.jobId());
        var erased = review;
        review = running(data.onOtherWork(scenario));
        copy(review, "COMPLETE");
        done("read", "1");

        var stores = copies.contributors();
        var receipts = store(stores, "person_evidence_copy");
        var store = store(stores, "review_step");
        var selected = store.select(person);
        assertThat(selected.rows()).as("one for each job").hasSize(1);
        assertThat(store.export(selected, person))
                .singleElement()
                .satisfies(row -> assertThat(row.path("jobId").asString())
                        .isEqualTo(erased.jobId().toString()));

        transactions.executeWithoutResult(status -> receipts.prepareErasure(receipts.select(person), person));

        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM review_step WHERE job_id=?", Integer.class, erased.jobId()))
                .isZero();
        assertThat(store.select(person).rows()).isEmpty();
        assertThat(rows()).as("the steps of other work").containsExactly("read/SUCCEEDED");
    }

    /** Also the steps of a copy that the new attempt replaced, whose receipt alone names the person. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheStepsOfAPersonFromAReviewThatANewAttemptGoesOnWith(boolean newCopy) {
        done("read", "\"a quote of the person\"");
        var person = namedByTheCopies();
        if (newCopy) copy(review, "COMPLETE");
        else {
            RuntimeJobTestData.reclaim(jdbc, job());
            run();
        }
        done("judge", "1");
        var last = fence();
        var receipts = store(copies.contributors(), "person_evidence_copy");

        transactions.executeWithoutResult(status -> receipts.prepareErasure(receipts.select(person), person));

        assertThat(rows()).isEmpty();
        assertThat(answer(() -> steps.begin(last, step("read")))).isEqualTo(ENDED);
        assertThat(rows()).isEmpty();
    }

    /** A person whom the receipt of each copy of the review names so far. */
    private PersonScope namedByTheCopies() {
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://steps-" + UUID.randomUUID() + ".example"));
        jdbc.update("""
                UPDATE person_evidence_copy SET payload=payload || jsonb_build_object('identities', jsonb_build_array(
                  jsonb_build_object('providerType','GITLAB','providerOrigin',?::text,'subject','42'))) WHERE job_id=?
                """, provider.getServerUrl(), review.jobId());
        return new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)), List.of());
    }

    @Test
    void shouldTakeTheLocksOfAStepBesideARequeue() {
        var last = fence();
        Supplier<Object> requeue = () -> answer(() -> transactions.executeWithoutResult(
                status -> reviewRuns.requeue(review.jobId(), last, AgentRuns.Charge.FREE, Duration.ZERO, null)));

        var requeueFirst = meetings.meet(
                Tx.stopping(requeue, "update review_job"),
                Tx.running(() -> answer(() -> steps.begin(last, step("read")))));
        assertThat(requeueFirst.secondWaited()).as("the step waits for nothing").isFalse();
        assertThat(requeueFirst.second()).isEqualTo("CONTEXT_BUSY");
        assertThat(answer(() -> steps.begin(last, step("read")))).isEqualTo(ENDED);

        review = running(data.onOtherWork(scenario));
        copy(review, "COMPLETE");
        var next = fence();
        var stepFirst = meetings.meet(
                Tx.stopping(() -> steps.begin(next, step("read")), INSERT),
                Tx.running(() -> answer(() -> transactions.executeWithoutResult(status ->
                        reviewRuns.requeue(review.jobId(), next, AgentRuns.Charge.FREE, Duration.ZERO, null)))));
        assertThat(stepFirst.secondWaited()).isTrue();
        assertThat(stepFirst.second()).isEqualTo("ok");
        assertThat(rows()).containsExactly("read/RUNNING");
    }

    @Test
    void shouldTakeTheLocksOfAStepBesideAPurge() {
        Tx<Object> purge = Tx.stopping(() -> answer(this::purge), "DELETE FROM review_job WHERE workspace_id");

        var stepFirst =
                meetings.meet(Tx.stopping(() -> steps.begin(fence(), step("read")), INSERT), Tx.running(purge.work()));
        assertThat(stepFirst.secondWaited()).isTrue();
        assertThat(stepFirst.second()).isEqualTo("ok");
        assertThat(rows()).isEmpty();

        review = running(data.onOtherWork(scenario));
        copy(review, "COMPLETE");
        var last = fence();
        var purgeFirst = meetings.meet(purge, Tx.running(() -> answer(() -> steps.begin(last, step("read")))));
        assertThat(purgeFirst.secondWaited()).as("the step waits for nothing").isFalse();
        assertThat(purgeFirst.second()).isEqualTo("CONTEXT_BUSY");
        assertThat(rows()).isEmpty();
    }

    /** What a purge takes, in its order: the workspace, then its jobs. */
    private void purge() {
        transactions.executeWithoutResult(status -> {
            jdbc.queryForList("SELECT 1 FROM workspace WHERE id=? FOR UPDATE", workspace);
            jdbc.update("UPDATE review_item SET job_id=NULL WHERE workspace_id=?", workspace);
            jdbc.update("DELETE FROM review_job WHERE workspace_id=?", workspace);
        });
    }

    @Test
    void shouldReadTheStepsWithTheContentsOfOnlyOne() {
        review = admissions.onCloudModel(
                admissions.about(scenario, scenario.account().getId(), ReviewAudience.OPERATIONAL));
        copy(review, "COMPLETE");
        String check = "check" + round("src/App.java");
        done(check, "{\"quote\":\"text\"}");
        var failed = steps.begin(fence(), step(check + "/judge"));
        steps.fail(fence(), failed.stepId(), ReviewStepReason.MODEL_FAILED, "The model said: text");
        String shown = "steps[1]/check[2]";

        var read = view(check);
        assertThat(read.content()).isEqualTo(ReviewStepView.Content.STORED);
        assertThat(read.path()).isEqualTo(shown);
        assertThat(read.endedAt()).isNotNull();
        assertThat(read.output()).isEqualTo(json("{\"quote\":\"text\"}"));
        var judge = view(check + "/judge");
        assertThat(judge.reason()).isEqualTo(ReviewStepReason.MODEL_FAILED);
        assertThat(judge.path()).isEqualTo(shown + "/judge");
        assertThat(judge.parentPath()).isEqualTo(shown);
        assertThat(judge.error()).isEqualTo("The model said: text");
        assertThat(query.ofReview(workspace, reviewId()))
                .as("the list")
                .extracting(ReviewStepView::path)
                .containsExactly("steps[1]", shown, shown + "/judge");
        assertThat(query.ofReview(workspace, reviewId())).allSatisfy(each -> {
            assertThat(each.output()).isNull();
            assertThat(each.error()).isNull();
            assertThat(each.content()).isEqualTo(ReviewStepView.Content.STORED);
        });
    }

    private ReviewAdmissionData.Pending running(ReviewIntegrationData.Scenario of) {
        return admissions.onCloudModel(
                admissions.pending(of, Instant.now(), of.account().getId()));
    }

    private PinnedWorkflow pinned(long workspaceId, long versionId) {
        return Objects.requireNonNull(
                workflows.pinned(workspaceId, Set.of(versionId)).get(versionId));
    }

    /** A new version of the scenario's practice that names a package with the steps of these tests. */
    private long version(ReviewIntegrationData.Scenario of, String key, String program) {
        long id = Objects.requireNonNull(of.workspace().getId());
        var definition = DefinitionTestFixtures.definition();
        var names = Stream.of("decide", "branch", "read", "judge", "list", "other", "open", "next", "missing", "check");
        var manifest = JSON.writeValueAsString(Map.of(
                "format",
                "hephaestus.workflow/1",
                "name",
                "Steps",
                "runsTogether",
                true,
                "steps",
                names.map(name -> {
                            var listed = new HashMap<>(Map.of(
                                    "name",
                                    name,
                                    "label",
                                    name,
                                    "kind",
                                    kindOf(name).name()));
                            if (kindOf(name) == ReviewStepKind.WORKFLOW) listed.put("file", "lib/child.ts");
                            return listed;
                        })
                        .toList(),
                "practices",
                Map.of(
                        PRACTICE,
                        Map.of("itemKind", of.item().getKind().value(), "modelPurposes", List.of("review-agent")))));
        long workflow = packages.save(
                id,
                key,
                Map.of("workflow.json", manifest, "workflow.ts", program, "lib/child.ts", "export {};\n"),
                null);
        var version = versions.appendWithWorkflow(of.practice(), definition, new WorkflowPin(workflow, PRACTICE), null);
        return Objects.requireNonNull(version.getId());
    }

    /** Opens the run of the package for the claim that holds the job now. */
    private void run() {
        String identity = invocation().identity();
        steps.begin(
                fence(),
                new ReviewSteps.Begin(
                        ReviewStepPath.parse(root()).orElseThrow(),
                        ReviewStepKind.WORKFLOW,
                        practice.workflow().digest(),
                        CanonicalDigest.sha256Hex(identity),
                        identity));
    }

    /** The place of the run. */
    private String root() {
        return ReviewStepPath.root("steps", invocation().identity());
    }

    private WorkflowInvocation invocation() {
        return new WorkflowInvocation(
                practice.workflow().id(),
                List.of(Objects.requireNonNull(review.scenario().practice().getId())));
    }

    private static String round(String key) {
        return "[" + CanonicalDigest.sha256Hex(key).substring(0, 32) + "]";
    }

    /**
     * A copy of the work whose receipt names nobody yet, as the job's current one, and the open run on it. A claim keeps
     * its copy, so another copy comes with another claim.
     */
    private void copy(ReviewAdmissionData.Pending of, String dependencies) {
        if (job().getEvidenceCopyId() != null) RuntimeJobTestData.reclaim(jdbc, job());
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (?,?,?,'READY',
                  jsonb_build_object('attempt',0,'identities','[]'::jsonb,'repositories','[]'::jsonb,'dependencies',?::text,
                    'copy',jsonb_build_object('expiresAt',now()+interval '24 hours')))
                """, id, of.review().getWorkspaceId(), of.jobId(), dependencies);
        jdbc.update("UPDATE review_job SET evidence_copy_id=? WHERE id=?", id, of.jobId());
        owner.update(
                "UPDATE review SET checks=jsonb_set(checks,'{invocations}',CAST(? AS jsonb)) WHERE id=?",
                JSON.writeValueAsString(List.of(invocation())),
                of.review().getId());
        run();
    }

    /** The results of the review are final. */
    private void seal() {
        jdbc.update(
                "UPDATE review_job SET admission_attempt=0,admission_digest=? WHERE id=?",
                "b".repeat(64),
                review.jobId());
    }

    private void complete(Instant at) {
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='COMPLETED',processing_status='DONE',completed_at=? WHERE id=?",
                Timestamp.from(at),
                review.jobId());
    }

    private void expire(Instant cutoff) {
        transactions.executeWithoutResult(status -> jobs.expireSteps(cutoff, 10_000));
    }

    private ReviewJob job() {
        return jobs.findById(review.jobId()).orElseThrow();
    }

    private AgentRunFence fence() {
        return RuntimeJobTestData.fence(jdbc, job());
    }

    private UUID reviewId() {
        return review.review().getId();
    }

    private List<UUID> reviewIds() {
        return List.of(reviewId());
    }

    private ReviewSteps.Begin step(String path) {
        return step(kindOf(ReviewStepPath.parse(path).orElseThrow().name()), path);
    }

    private static ReviewStepKind kindOf(String name) {
        return switch (name) {
            case "check" -> ReviewStepKind.WORKFLOW;
            case "read" -> ReviewStepKind.READ;
            case "branch", "decide" -> ReviewStepKind.CODE;
            default -> ReviewStepKind.AGENT;
        };
    }

    /** @param path the place inside the run, as each path of these tests */
    private ReviewSteps.Begin step(ReviewStepKind kind, String path) {
        return new ReviewSteps.Begin(
                ReviewStepPath.parse(root() + "/" + path).orElseThrow(),
                kind,
                practice.workflow().digest(),
                CanonicalDigest.sha256Hex(path),
                null);
    }

    private void done(String path, String output) {
        var begun = steps.begin(fence(), step(path));
        assertThat(begun.output()).isNull();
        succeed(begun.stepId(), output);
    }

    private void succeed(UUID step, String output) {
        steps.succeed(fence(), step, json(output));
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    private static PersonDataCatalog.Store store(List<PersonDataContributor> stores, String name) {
        return stores.stream()
                .map(PersonDataCatalog.Store.class::cast)
                .filter(store -> store.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private ReviewStepView view(String path) {
        var id = owner.queryForObject(
                "SELECT id FROM review_step WHERE job_id=? AND path=?",
                UUID.class,
                review.jobId(),
                root() + "/" + path);
        return query.one(workspace, reviewId(), Objects.requireNonNull(id)).orElseThrow();
    }

    /** The steps inside the run. */
    private List<String> rows() {
        return owner.query("""
                SELECT substr(path,position('/' in path)+1)||'/'||status FROM review_step
                WHERE job_id=? AND path LIKE '%/%' ORDER BY path
                """, (rs, row) -> Objects.requireNonNull(rs.getString(1)), review.jobId());
    }

    private int contents() {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM review_step WHERE job_id=? AND path LIKE '%/%' AND content IS NOT NULL",
                Integer.class, review.jobId()));
    }

    private double interrupted() {
        return meters.get(PracticeMetrics.REVIEW_STEPS_ENDED)
                .tags("kind", "agent", "status", "interrupted", "reason", "none")
                .counter()
                .count();
    }

    private static Object answer(Runnable work) {
        return answer(() -> {
            work.run();
            return "ok";
        });
    }

    /** What the work returned, or the code with which it was refused. */
    private static <T> Object answer(Supplier<@Nullable T> work) {
        try {
            return Objects.requireNonNull(work.get());
        } catch (ResponseStatusException refused) {
            return Objects.requireNonNull(refused.getReason());
        } catch (StaleRunException | AuthorityRefusedException ended) {
            return ENDED;
        }
    }
}

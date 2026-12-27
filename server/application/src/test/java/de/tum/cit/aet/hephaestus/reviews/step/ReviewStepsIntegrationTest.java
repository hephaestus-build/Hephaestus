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
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
                Tx.stopping(() -> steps.begin(fence(), step("read")), INSERT),
                Tx.running(() -> answer(() -> steps.begin(fence(), step("read")))));

        assertThat(both.secondWaited()).isTrue();
        assertThat(both.second()).as("it calls again").isEqualTo("CONTEXT_BUSY");
        assertThat(steps.begin(fence(), step("read"))).isEqualTo(both.first());

        var id = both.first().stepId();
        steps.succeed(fence(), id, json("{\"a\":1}"));
        assertThat(answer(() -> succeed(id, "{\"a\":1}")))
                .as("the answer was lost")
                .isEqualTo("ok");
        assertThat(answer(() -> succeed(id, "{\"a\":2}"))).isEqualTo("STEP_REFUSED");
        assertThat(rows()).containsExactly("read/1/SUCCEEDED");
    }

    /** The loop stood in its second vote when its server was lost. */
    @Test
    void shouldAskForNoFinishedStepAgainAfterALostServer() {
        var lost = fence();
        done("list", "[\"a\",\"b\"]");
        done("judge~1", "\"yes\"", "list");
        var open = steps.begin(lost, step("judge~2", "list"));
        double interrupted = interrupted();

        RuntimeJobTestData.reclaim(jdbc, job());

        assertThat(answer(() -> steps.begin(lost, step("list")))).isEqualTo(ENDED);
        assertThat(answer(() -> steps.succeed(lost, open.stepId(), json("1")))).isEqualTo(ENDED);
        assertThat(answer(() -> steps.begin(fence(), step("list"))))
                .as("the new claim has not opened the run")
                .isEqualTo("STEP_REFUSED");
        run();
        assertThat(steps.begin(fence(), step("list")).output()).isEqualTo(json("[\"a\",\"b\"]"));
        assertThat(steps.begin(fence(), step("judge~1", "list")).output()).isEqualTo(json("\"yes\""));
        assertThat(answer(() -> steps.succeed(fence(), open.stepId(), json("1"))))
                .as("a try of the lost claim")
                .isEqualTo("STEP_REFUSED");
        var again = steps.begin(fence(), step("judge~2", "list"));
        assertThat(again.output())
                .as("the first vote does not count as the second")
                .isNull();
        assertThat(again.tryNumber()).isEqualTo(2);
        assertThat(rows())
                .containsExactly(
                        "judge~1/1/SUCCEEDED", "judge~2/1/INTERRUPTED", "judge~2/2/RUNNING", "list/1/SUCCEEDED");
        assertThat(interrupted()).isEqualTo(interrupted + 1);
    }

    /** The text of a refused name is stored nowhere. */
    @Test
    void shouldStoreNoStepThatTheRunOfThePackageCannotHave() {
        var read = step("read");
        for (var refused : List.of(
                step("a-word-from-the-work"),
                step("read/a-word-from-the-work"),
                step(ReviewStepKind.WORKFLOW, "read"),
                new ReviewSteps.Begin(
                        read.path(), read.kind(), "c".repeat(64), read.inputDigest(), read.dependsOn(), null),
                new ReviewSteps.Begin(
                        ReviewStepPath.parse("read").orElseThrow(),
                        read.kind(),
                        read.workflowDigest(),
                        read.inputDigest(),
                        read.dependsOn(),
                        null)))
            assertThat(answer(() -> steps.begin(fence(), refused)))
                    .as(refused.path().value())
                    .isEqualTo("STEP_REFUSED");
        done("read", "1");
        assertThat(rows()).containsExactly("read/1/SUCCEEDED");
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
        assertThat(rows()).containsExactly("judge/1/RUNNING", "read/1/SUCCEEDED");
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
        done("read", "1");
        copy(review, "COMPLETE");

        assertThat(answer(() -> steps.begin(fence(), step("judge", "read")))).isEqualTo("STEP_DEPENDENCY");
        var second = steps.begin(fence(), step("read"));
        assertThat(second.output()).isNull();
        assertThat(second.tryNumber()).isEqualTo(2);
        steps.succeed(fence(), second.stepId(), json("2"));
        assertThat(steps.begin(fence(), step("read")).output()).isEqualTo(json("2"));
    }

    @Test
    void shouldRefuseAStepThatRestsOnSomethingElseThanBefore() {
        done("read", "1");
        done("other", "1");
        done("judge", "1", "read");
        steps.begin(fence(), step("open", "read"));

        assertThat(answer(() -> steps.begin(fence(), step("judge", "other")))).isEqualTo("STEP_CHANGED");
        assertThat(answer(() -> steps.begin(fence(), step("judge", "read", "other"))))
                .isEqualTo("STEP_CHANGED");
        assertThat(answer(() -> steps.begin(fence(), step("open")))).isEqualTo("STEP_CHANGED");
        assertThat(answer(() -> steps.begin(fence(), step("next", "missing")))).isEqualTo("STEP_DEPENDENCY");
        assertThat(answer(() -> steps.begin(fence(), step("next", "open")))).isEqualTo("STEP_DEPENDENCY");
        assertThat(steps.begin(fence(), step("judge", "read")).output()).isEqualTo(json("1"));
    }

    @ParameterizedTest(name = "succeeded: {0}")
    @ValueSource(booleans = {true, false})
    void shouldRefuseAStepWithAnotherInputThanBefore(boolean succeeded) {
        var begun = steps.begin(fence(), step("read"));
        if (succeeded) succeed(begun.stepId(), "1");

        var changed = step("read");
        assertThat(answer(() -> steps.begin(
                        fence(),
                        new ReviewSteps.Begin(
                                changed.path(),
                                changed.kind(),
                                changed.workflowDigest(),
                                "d".repeat(64),
                                changed.dependsOn(),
                                null))))
                .isEqualTo("STEP_CHANGED");
        assertThat(steps.begin(fence(), step("read")).stepId()).isEqualTo(begun.stepId());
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
    void shouldTakeOnlyTheAgentStepOfAPracticeForItsJobAndTheCopyThatTheJobHasNow() {
        String judge = "judge" + round(PRACTICE);
        done(judge, "1");
        done("other" + round("another-practice"), "1");
        done("list", "1");
        steps.begin(fence(), step("open" + round(PRACTICE)));
        var read = steps.begin(fence(), step(ReviewStepKind.READ, "read" + round(PRACTICE)));
        succeed(read.stepId(), "1");

        assertThat(checked(judge)).isTrue();
        assertThat(checked("open" + round(PRACTICE))).as("it still runs").isFalse();
        assertThat(checked("missing" + round(PRACTICE))).isFalse();
        assertThat(checked("other" + round("another-practice"))).isFalse();
        assertThat(checked("list")).as("a step of no practice").isFalse();
        assertThat(checked("read" + round(PRACTICE))).as("no agent step").isFalse();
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
    void shouldEndAReviewWhoseSuccessLostItsContents() {
        done("read", "null");
        assertThat(steps.begin(fence(), step("read")).output()).isEqualTo(json("null"));

        owner.update("UPDATE review_step SET content=NULL WHERE job_id=?", review.jobId());

        assertThat(answer(() -> steps.begin(fence(), step("read")))).isEqualTo("STEP_EXPIRED");
        assertThat(view("read").content()).isEqualTo(ReviewStepView.Content.EXPIRED);
    }

    @Test
    void shouldLimitTheTriesOfAStepAndTheSizeOfItsOutput() {
        var open = steps.begin(fence(), step("read"));
        String large = "\"" + "ä".repeat(ReviewStepLimits.OUTPUT_BYTES / 2) + "\"";
        assertThat(answer(() -> succeed(open.stepId(), large))).isEqualTo("LIMIT");
        assertThat(answer(() -> succeed(open.stepId(), "\"a\\u0000\""))).isEqualTo("INVALID_OUTPUT");
        steps.fail(fence(), open.stepId(), ReviewStepReason.LIMIT, "too large");

        for (int tryNumber = 2; tryNumber <= ReviewStepLimits.TRIES; tryNumber++) {
            var next = steps.begin(fence(), step("read"));
            assertThat(next.tryNumber()).isEqualTo(tryNumber);
            steps.fail(fence(), next.stepId(), ReviewStepReason.TIMED_OUT, null);
        }
        assertThat(answer(() -> steps.begin(fence(), step("read")))).isEqualTo("STEP_LIMIT");

        owner.update("UPDATE review_step SET content_bytes=? WHERE id=?", ReviewStepLimits.JOB_BYTES, open.stepId());
        assertThat(answer(() -> steps.begin(fence(), step("next")))).isEqualTo("STEP_LIMIT");

        copy(review, "COMPLETE");
        assertThat(steps.begin(fence(), step("next")).tryNumber())
                .as("the size counts for one copy")
                .isEqualTo(1);
        assertThat(answer(() -> steps.begin(fence(), step("read"))))
                .as("the tries count for the review")
                .isEqualTo("STEP_LIMIT");
    }

    @Test
    void shouldAcceptTheSameEndAgainWhenTheStepsHaveNoRoomLeft() {
        done("read", "1");
        var judge = steps.begin(fence(), step("judge", "read"));
        succeed(judge.stepId(), "1");
        var open = steps.begin(fence(), step("open"));
        // One byte is left without the names of the steps that judge rests on.
        owner.update(
                "UPDATE review_step SET content_bytes=?-(SELECT sum(content_bytes) FROM review_step WHERE job_id=?"
                        + " AND id<>?) WHERE id=?",
                ReviewStepLimits.JOB_BYTES - 1,
                review.jobId(),
                judge.stepId(),
                judge.stepId());

        assertThat(answer(() -> succeed(judge.stepId(), "1"))).isEqualTo("ok");
        assertThat(answer(() -> succeed(open.stepId(), "1"))).isEqualTo("LIMIT");
        assertThat(answer(() -> steps.begin(fence(), step("next")))).isEqualTo("STEP_LIMIT");

        double interrupted = interrupted();
        owner.update("UPDATE review_step SET content_bytes=1 WHERE id=?", judge.stepId());
        RuntimeJobTestData.reclaim(jdbc, job());
        run();
        owner.update("UPDATE review_step SET content_bytes=? WHERE id=?", ReviewStepLimits.JOB_BYTES, judge.stepId());
        assertThat(answer(() -> steps.begin(fence(), step("open")))).isEqualTo("STEP_LIMIT");
        assertThat(rows()).contains("open/1/RUNNING");
        assertThat(interrupted()).as("no try ended").isEqualTo(interrupted);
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
        assertThat(rows()).containsExactly("read/1/SUCCEEDED");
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
        assertThat(rows()).containsExactly("read/1/SUCCEEDED");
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
        assertThat(rows()).containsExactly("read/1/SUCCEEDED");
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
        done("read", "1");

        UUID copy = CapturedCopies.publish(captures, inputs, job(), Map.of());

        assertThat(contents()).isZero();
        run();
        done("read", "2");
        RuntimeJobTestData.reclaim(jdbc, job());
        captures.adoptCopy(job(), copy, () -> CapturedCopies.noFiles().apply(copy), () -> {});
        run();
        assertThat(steps.begin(fence(), step("read")).output()).isEqualTo(json("2"));
        assertThat(rows()).containsExactly("read/1/SUCCEEDED", "read/2/SUCCEEDED");
    }

    /** The composition of a sealed review reads another copy, and its steps are still there for readers. */
    @Test
    void shouldKeepTheContentsWhenTheCompositionPublishesItsCopy() throws Exception {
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
        assertThat(rows()).containsExactly("read/1/SUCCEEDED");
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
        assertThat(rows()).containsExactly("read/1/SUCCEEDED");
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
        assertThat(rows()).as("the steps of other work").containsExactly("read/1/SUCCEEDED");
    }

    /** Also the steps of a copy that the new attempt replaced, whose receipt alone names the person. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheStepsOfAPersonFromAReviewThatANewAttemptGoesOnWith(boolean newCopy) {
        done("read", "\"a quote of the person\"");
        var person = namedByTheCopies();
        RuntimeJobTestData.reclaim(jdbc, job());
        if (newCopy) copy(review, "COMPLETE");
        else run();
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
        assertThat(rows()).containsExactly("read/1/RUNNING");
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

    @ParameterizedTest
    @EnumSource(value = ReviewAudience.class, names = "TEAM", mode = EnumSource.Mode.EXCLUDE)
    void shouldKeepTheContentsOfAPersonsOwnReviewFromStaff(ReviewAudience audience) {
        review = admissions.onCloudModel(
                admissions.about(scenario, scenario.account().getId(), audience));
        copy(review, "COMPLETE");
        String check = "check" + round("src/App.java");
        done(check, "{\"quote\":\"text\"}");
        var failed = steps.begin(fence(), step(check + "/judge~2", check));
        steps.fail(fence(), failed.stepId(), ReviewStepReason.MODEL_FAILED, "The model said: text");
        boolean personal = audience == ReviewAudience.PERSONAL;
        var content = personal ? ReviewStepView.Content.HIDDEN : ReviewStepView.Content.STORED;

        String shown = personal ? "steps[1]/check[2]" : root() + "/" + check;

        var read = view(check);
        assertThat(read.content()).isEqualTo(content);
        assertThat(read.path()).isEqualTo(shown);
        assertThat(read.outputDigest() == null).isEqualTo(personal);
        assertThat(read.startedAt() == null).isEqualTo(personal);
        assertThat(read.output()).isEqualTo(personal ? null : json("{\"quote\":\"text\"}"));
        var judge = view(check + "/judge~2");
        assertThat(judge.reason()).isEqualTo(ReviewStepReason.MODEL_FAILED);
        assertThat(judge.path()).isEqualTo(shown + "/judge~2");
        assertThat(judge.parentPath()).isEqualTo(shown);
        assertThat(judge.dependsOn()).containsExactly(shown);
        assertThat(judge.error()).isEqualTo(personal ? null : "The model said: text");
        assertThat(query.ofReview(workspace, reviewId()))
                .as("the list")
                .extracting(ReviewStepView::path)
                .containsExactly(personal ? "steps[1]" : root(), shown, shown + "/judge~2");
        assertThat(query.ofReview(workspace, reviewId())).allSatisfy(each -> {
            assertThat(each.output()).isNull();
            assertThat(each.error()).isNull();
            assertThat(each.content()).isEqualTo(content);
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
        var names = Stream.of("read", "judge", "list", "other", "open", "next", "missing", "check");
        var manifest = JSON.writeValueAsString(Map.of(
                "format",
                "hephaestus.workflow/1",
                "name",
                "Steps",
                "runsTogether",
                true,
                "steps",
                names.map(name -> Map.of("name", name, "label", name)).toList(),
                "practices",
                Map.of(
                        PRACTICE,
                        Map.of(
                                "itemKind",
                                of.item().getKind().value(),
                                "modelPurposes",
                                List.of("review-agent"),
                                "reads",
                                definition.reads()))));
        long workflow = packages.save(id, key, Map.of("workflow.json", manifest, "workflow.ts", program), null);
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
                        List.of(),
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

    /** A copy of the work whose receipt names nobody yet, as the job's current one, and the open run on it. */
    private void copy(ReviewAdmissionData.Pending of, String dependencies) {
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

    private ReviewSteps.Begin step(String path, String... dependsOn) {
        return step(ReviewStepKind.AGENT, path, dependsOn);
    }

    /** @param path the place inside the run, as each path of these tests */
    private ReviewSteps.Begin step(ReviewStepKind kind, String path, String... dependsOn) {
        return new ReviewSteps.Begin(
                ReviewStepPath.parse(root() + "/" + path).orElseThrow(),
                kind,
                practice.workflow().digest(),
                CanonicalDigest.sha256Hex(path),
                Stream.of(dependsOn).map(each -> root() + "/" + each).toList(),
                null);
    }

    private void done(String path, String output, String... dependsOn) {
        var begun = steps.begin(fence(), step(path, dependsOn));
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
                SELECT substr(path,length(parent_path)+2)||'/'||try_number||'/'||status FROM review_step
                WHERE job_id=? AND parent_path IS NOT NULL ORDER BY path,try_number
                """, (rs, row) -> Objects.requireNonNull(rs.getString(1)), review.jobId());
    }

    private int contents() {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM review_step WHERE job_id=? AND parent_path IS NOT NULL AND content IS NOT NULL",
                Integer.class,
                review.jobId()));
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

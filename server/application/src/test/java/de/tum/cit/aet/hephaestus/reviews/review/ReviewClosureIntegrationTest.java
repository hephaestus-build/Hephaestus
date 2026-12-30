package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@DisplayName("Closing a review closes what it never measured")
class ReviewClosureIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ReviewService reviews;

    @Autowired
    ReviewJobCompletionService completion;

    @Autowired
    ReviewRuntimeRepository runtimeRows;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ReviewStart starts;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    MeterRegistry meters;

    @Test
    void shouldCountAReplacedReviewAndCloseItsMembersAndAssignments() {
        var scenario = data.scenario();
        var ordered = Instant.now().minusSeconds(60);
        var review = data.activeReview(
                scenario, Objects.requireNonNull(scenario.account().getId()), ReviewStatus.QUEUED, ordered, null);
        long workspace = review.getWorkspaceId();
        var ref = new ItemRef(
                workspace,
                review.getItemId(),
                scenario.item().getKind(),
                scenario.item().getSourceId(),
                null,
                null);
        var source = new SourceKind("scm.pull-request.core");
        jdbc.update(
                "UPDATE review_practice SET capture_decision=CAST(? AS jsonb) WHERE workspace_id=? AND review_id=?",
                "{\"sourceFingerprints\":{\"scm.pull-request.core\":\"" + "a".repeat(64) + "\"}}",
                workspace,
                review.getId());
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(source, "b".repeat(64)), null))
                .when(productItems)
                .read(ref, Set.of(source), null, null);
        var event = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO item_event (id,workspace_id,item_id,name,item_version,occurred_at,found_by)"
                        + " VALUES (?,?,?,'scm.pull_request.synchronized','new-head',?,'WEBHOOK')",
                event,
                workspace,
                review.getItemId(),
                Timestamp.from(ordered.plusSeconds(30)));
        OccasionHistory.decide(event, "RECORDED", null, null);
        double before = ended("cancelled", "replaced");

        var replaced = transactions.execute(ignored -> starts.replaceByNewerOccasion(workspace, review.getId()));
        assertThat(replaced).isEqualTo(ReviewStopReason.REPLACED);

        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .isEqualTo("CANCELLED/REPLACED");
        assertThat(jdbc.queryForList(
                        "SELECT state||'/'||reason FROM review_item WHERE workspace_id=? AND review_id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .containsExactly("WITHHELD/REPLACED");
        assertThat(jdbc.queryForList(
                        "SELECT status||'/'||reason FROM review_practice WHERE workspace_id=? AND review_id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .containsExactly("WITHHELD/REPLACED");
        assertThat(ended("cancelled", "replaced")).isEqualTo(before + 1);
        var replacedAgain = transactions.execute(ignored -> starts.replaceByNewerOccasion(workspace, review.getId()));
        assertThat(replacedAgain).isNull();
        assertThat(ended("cancelled", "replaced")).isEqualTo(before + 1);
    }

    @Test
    void shouldEndAQueuedEventReviewBeforeItsSandboxWhenANewerReviewTakesOverEveryPractice() {
        var scenario = data.scenario();
        long account = known(scenario.account());
        var older = data.activeReview(
                scenario, account, ReviewStatus.QUEUED, Instant.now().minusSeconds(120), null);
        var newer = data.activeReview(
                scenario, account, ReviewStatus.QUEUED, Instant.now().minusSeconds(60), null);
        long workspace = older.getWorkspaceId();
        double before = ended("cancelled", "replaced");

        var stopped = transactions.execute(ignored -> starts.endIfUnwanted(workspace, older.getId()));

        assertThat(stopped).isEqualTo(ReviewStopReason.REPLACED);
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        older.getId()))
                .isEqualTo("CANCELLED/REPLACED");
        assertThat(jdbc.queryForList(
                        "SELECT state||'/'||reason FROM review_item WHERE workspace_id=? AND review_id=?",
                        String.class,
                        workspace,
                        older.getId()))
                .containsExactly("WITHHELD/REPLACED");
        assertThat(jdbc.queryForList(
                        "SELECT status||'/'||reason FROM review_practice WHERE workspace_id=? AND review_id=?",
                        String.class,
                        workspace,
                        older.getId()))
                .containsExactly("WITHHELD/REPLACED");
        assertThat(ended("cancelled", "replaced")).isEqualTo(before + 1);
        assertThat(recorded(older.getId()))
                .as("the review took the person up, though every practice ended before the review did")
                .containsExactly("PERSON SILENT NEWER_REVIEW", "WORK SILENT NEWER_REVIEW");
        var again = transactions.execute(ignored -> starts.endIfUnwanted(workspace, older.getId()));
        assertThat(again).as("an ended review is never ended twice").isNull();
        assertThat(ended("cancelled", "replaced")).isEqualTo(before + 1);
        var newest = transactions.execute(ignored -> starts.endIfUnwanted(workspace, newer.getId()));
        assertThat(newest).as("the newest revision is never ended").isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        newer.getId()))
                .isEqualTo("QUEUED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"repository", "person"})
    void shouldEndAQueuedEventReviewWithTheScopeAsTheReasonOnlyWhenTheScopeNoLongerCoversIt(String left) {
        var scenario = data.scenario();
        var review = data.activeReview(
                scenario,
                Objects.requireNonNull(scenario.account().getId()),
                ReviewStatus.QUEUED,
                Instant.now().minusSeconds(60),
                null);
        long workspace = review.getWorkspaceId();
        inARepository(workspace, review.getItemId());
        FeedbackSettingsFixtures.pause(workspace);
        var kept = transactions.execute(ignored -> starts.endIfUnwanted(workspace, review.getId()));
        assertThat(kept)
                .as("a setting that is not about the review ends nothing")
                .isNull();

        switch (left) {
            case "repository" ->
                PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE review_settings SET review_scope_repositories='SELECTED' WHERE workspace_id=?",
                                workspace);
            default ->
                PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE review_settings SET review_scope_people='SELECTED' WHERE workspace_id=?",
                                workspace);
        }
        var stopped = transactions.execute(ignored -> starts.endIfUnwanted(workspace, review.getId()));

        assertThat(stopped).isEqualTo(ReviewStopReason.STALE_ROLLOUT_REVISION);
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .isEqualTo("CANCELLED/STALE_ROLLOUT_REVISION");
        assertThat(jdbc.queryForList(
                        "SELECT state||'/'||reason FROM review_item WHERE workspace_id=? AND review_id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .containsExactly("WITHHELD/OUTSIDE_REVIEW_SCOPE");
        assertThat(jdbc.queryForList(
                        "SELECT status||'/'||reason FROM review_practice WHERE workspace_id=? AND review_id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .containsExactly("WITHHELD/OUTSIDE_REVIEW_SCOPE");
    }

    private void inARepository(long workspace, long itemId) {
        // An item never changes its parent, so the test sets it past the guard.
        transactions.executeWithoutResult(ignored -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            jdbc.update("""
                WITH repository AS (INSERT INTO item(workspace_id,kind,source_id,created_at)
                  VALUES (?,'scm.repository',4242,now()) RETURNING id)
                UPDATE item SET parent_id=(SELECT id FROM repository) WHERE workspace_id=? AND id=?
                """, workspace, workspace, itemId);
        });
    }

    @Test
    void shouldKeepAQueuedEventReviewWhoseSourcesMovedWhenNoNewerReviewTakesItOver() {
        var scenario = data.scenario();
        var review = data.activeReview(
                scenario,
                Objects.requireNonNull(scenario.account().getId()),
                ReviewStatus.QUEUED,
                Instant.now().minusSeconds(60),
                null);
        long workspace = review.getWorkspaceId();
        fingerprinted(scenario, review, "b".repeat(64));

        var stopped = transactions.execute(ignored -> starts.endIfUnwanted(workspace, review.getId()));

        assertThat(stopped).as("the run captures the moved sources again").isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .isEqualTo("QUEUED");
        assertThat(jdbc.queryForList(
                        "SELECT state FROM review_item WHERE workspace_id=? AND review_id=?",
                        String.class,
                        workspace,
                        review.getId()))
                .containsExactly("LISTED");
    }

    @Test
    void shouldNeverEndAPersonsRequestBeforeItsStartThoughANewerReviewTakesItOver() {
        var scenario = data.scenario();
        long account = Objects.requireNonNull(scenario.account().getId());
        var request = data.activeReview(
                scenario, account, ReviewStatus.QUEUED, Instant.now().minusSeconds(120), account);
        data.activeReview(scenario, account, ReviewStatus.QUEUED, Instant.now().minusSeconds(60), null);
        long workspace = request.getWorkspaceId();

        var stopped = transactions.execute(ignored -> starts.endIfUnwanted(workspace, request.getId()));

        assertThat(stopped).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        request.getId()))
                .isEqualTo("QUEUED");
    }

    /** The review's practice read one source when it was captured, and that source now reads {@code current}. */
    private void fingerprinted(ReviewIntegrationData.Scenario scenario, Review review, String current) {
        long workspace = review.getWorkspaceId();
        var ref = new ItemRef(
                workspace,
                review.getItemId(),
                scenario.item().getKind(),
                scenario.item().getSourceId(),
                null,
                null);
        var source = new SourceKind("scm.pull-request.core");
        jdbc.update(
                "UPDATE review_practice SET capture_decision=CAST(? AS jsonb) WHERE workspace_id=? AND review_id=?",
                "{\"sourceFingerprints\":{\"scm.pull-request.core\":\"" + "a".repeat(64) + "\"}}",
                workspace,
                review.getId());
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(source, current), null))
                .when(productItems)
                .read(ref, Set.of(source), null, null);
    }

    private double ended(String status, String reason) {
        return meters.counter(PracticeMetrics.REVIEW_ENDED, "kind", "item", "status", status, "reason", reason)
                .count();
    }

    @Test
    void shouldCountARefusedSelectionAndKeepEachWithholdingReason() {
        var scenario = data.scenario();
        long workspace = scenario.workspace().getId();
        var ref = new ItemRef(
                workspace,
                scenario.item().getId(),
                scenario.item().getKind(),
                scenario.item().getSourceId(),
                null,
                null);
        var version = new ItemVersion("closure-selection", null);
        var pinned = new ItemSnapshot(
                ref,
                version,
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspace, null, 1L),
                Map.of(),
                List.of(),
                new ItemLabel(ref.itemId(), "Work", "Work", "pull request", 1, null, null, IntegrationKind.GITHUB));
        doReturn(pinned).when(productItems).pin(ref, version);
        doReturn(true).when(budget).canRequest(workspace, ReviewKind.ITEM, null);
        doReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)))
                .when(models)
                .models(workspace, List.of());
        double before = ended("partial", "readiness_refused");

        var id = reviews.request(ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(ref.itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .version(version)
                .requestedById(scenario.account().getId())
                .practiceIds(List.of(scenario.practice().getId()))
                .build());

        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        id))
                .isEqualTo("PARTIAL/READINESS_REFUSED");
        assertThat(jdbc.queryForList(
                        "SELECT state||'/'||reason FROM review_item WHERE workspace_id=? AND review_id=?",
                        String.class,
                        workspace,
                        id))
                .containsExactly("WITHHELD/ROLE_UNAVAILABLE");
        assertThat(jdbc.queryForList(
                        "SELECT status||'/'||reason FROM review_practice WHERE workspace_id=? AND review_id=?",
                        String.class,
                        workspace,
                        id))
                .containsExactly("WITHHELD/ROLE_UNAVAILABLE");
        assertThat(ended("partial", "readiness_refused")).isEqualTo(before + 1);
        assertThat(recorded(id))
                .as("a review that never took a person up has no record of them")
                .containsExactly("WORK SILENT NO_FEEDBACK");
    }

    @Test
    void shouldWithholdAReadyPracticeWhenItsRetryIsCancelledWhileQueued() {
        var pending = admissions.pending(data.scenario(), Instant.now(), null);
        // A lost attempt requeued: capture left the practice READY, and the job holds no claim.
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='QUEUED',completed_at=NULL,cancellation_reason=NULL,processing_status='NONE',started_at=NULL WHERE id=?",
                pending.jobId());
        transactions.executeWithoutResult(ignored -> starts.requeue(
                pending.review().getWorkspaceId(), pending.review().getId()));
        doReturn(Set.of(pending.jobId()))
                .when(runtime)
                .activeJobIds(
                        pending.review().getWorkspaceId(), pending.review().getId());

        double before = ended("cancelled", "cancelled");
        assertThat(reviews.cancel(
                        pending.review().getWorkspaceId(), pending.review().getId()))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        pending.review().getWorkspaceId(),
                        pending.review().getId()))
                .isEqualTo("QUEUED");
        assertThat(ended("cancelled", "cancelled")).isEqualTo(before);
        doReturn(Set.of())
                .when(runtime)
                .activeJobIds(
                        pending.review().getWorkspaceId(), pending.review().getId());
        ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
        completion.tick();

        assertClosedWithheld(pending, "CANCELLED");
        assertThat(ended("cancelled", "cancelled")).isEqualTo(before + 1);
    }

    @Test
    void shouldWithholdAQueuedPracticeWhenAReviewWithoutAJobIsCancelled() {
        var scenario = data.scenario();
        var pending = admissions.pending(scenario, Instant.now(), known(scenario.account()));
        jdbc.update(
                "UPDATE review_item SET job_id=NULL WHERE review_id=?",
                pending.review().getId());
        jdbc.update("DELETE FROM review_job WHERE id=?", pending.jobId());
        jdbc.update(
                "UPDATE review_practice SET status='QUEUED' WHERE review_id=?",
                pending.review().getId());

        double before = ended("cancelled", "cancelled");
        assertThat(reviews.cancel(
                        pending.review().getWorkspaceId(), pending.review().getId()))
                .isTrue();

        assertClosedWithheld(pending, "CANCELLED");
        assertThat(ended("cancelled", "cancelled")).isEqualTo(before + 1);
        assertThat(recorded(pending.review().getId()))
                .containsExactly("PERSON SILENT NO_FEEDBACK", "WORK SILENT NO_FEEDBACK");
    }

    /**
     * Settlement closes a review from its already cancelled job. Unknown attribution carries its own reason into the
     * review. A person-data cancellation keeps its reason on the job and closes the review as cancelled.
     */
    @ParameterizedTest
    @CsvSource({
        "PERSON_ATTRIBUTION_UNKNOWN, CANCELLED/PERSON_ATTRIBUTION_UNKNOWN",
        "PERSON_DATA_ERASED, CANCELLED/CANCELLED"
    })
    void shouldSettleAReviewFromItsJobsRecordedPersonDataCancellation(String cause, String ended) {
        var scenario = data.scenario();
        var pending = admissions.pending(scenario, Instant.now(), known(scenario.account()));
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='CANCELLED',started_at=NULL,completed_at=now(),cancellation_reason=?"
                        + " WHERE id=?",
                cause,
                pending.jobId());

        ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
        completion.tick();

        assertThat(jdbc.queryForObject(
                        "SELECT cancellation_reason FROM review_job WHERE id=?", String.class, pending.jobId()))
                .isEqualTo(cause);
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        pending.review().getWorkspaceId(),
                        pending.review().getId()))
                .isEqualTo(ended);
        assertThat(recorded(pending.review().getId()))
                .as("the review does not read as cancelled when nobody cancelled it")
                .containsExactly("PERSON SILENT NO_FEEDBACK", "WORK SILENT NO_FEEDBACK");
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETE", "PARTIAL"})
    void shouldRecordMissingFeedbackWhenTheReviewSettlesWithSavedResults(String status) {
        var scenario = data.scenario();
        known(scenario.account());
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now(), ReviewStatus.RUNNING);
        long workspace = result.getWorkspaceId();
        var reviewId = result.getReviewId();
        var now = Instant.now();
        nameTheAuthorOfThePractice(workspace, reviewId);
        var counter = meters.get(PracticeMetrics.REVIEW_FEEDBACK_FAILED)
                .tag("reason", "WORKFLOW_FAILED")
                .counter();
        var before = counter.count();
        var settled = new ReviewCompletion(ReviewStatus.valueOf(status), null, now, now, true);

        reviews.complete(workspace, reviewId, settled);
        reviews.complete(workspace, reviewId, settled);

        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||feedback_writing FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        reviewId))
                .isEqualTo(status + "/FAILED");
        assertThat(jdbc.queryForObject(
                        "SELECT outcome FROM result WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        result.getId()))
                .isEqualTo("NOT_MET");
        assertThat(recorded(reviewId)).containsExactly("PERSON SILENT NOT_WRITTEN", "WORK SILENT NO_FEEDBACK");
        assertThat(counter.count()).isEqualTo(before + 1);
    }

    @Test
    void shouldRecordThatBackfillOnlyProducesObservations() {
        var scenario = data.scenario();
        known(scenario.account());
        var now = Instant.now();
        var result = data.result(scenario, ResultOutcome.NOT_MET, now, ReviewStatus.RUNNING);
        long workspace = result.getWorkspaceId();
        var reviewId = result.getReviewId();
        nameTheAuthorOfThePractice(workspace, reviewId);
        jdbc.update(
                "UPDATE review SET origin='BACKFILL',requested_by_id=NULL WHERE workspace_id=? AND id=?",
                workspace,
                reviewId);

        reviews.complete(workspace, reviewId, new ReviewCompletion(ReviewStatus.COMPLETE, null, now, now, true));

        assertThat(recorded(reviewId)).containsExactly("PERSON SILENT OBSERVATIONS_ONLY", "WORK SILENT NO_FEEDBACK");
        assertThat(jdbc.queryForObject(
                        "SELECT feedback_writing FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        reviewId))
                .isNull();
    }

    @ParameterizedTest
    @CsvSource({"WORK,NO_FEEDBACK,NOT_WRITTEN", "PAGE,NOT_WRITTEN,NO_FEEDBACK"})
    void shouldRecordFeedbackFailureForTheDestinationThatFailed(String place, String personal, String work) {
        var scenario = data.scenario();
        long person = known(scenario.account());
        var now = Instant.now();
        var result = data.result(scenario, ResultOutcome.NOT_MET, now, ReviewStatus.RUNNING);
        long workspace = result.getWorkspaceId();
        var reviewId = result.getReviewId();
        nameTheAuthorOfThePractice(workspace, reviewId);
        var job = data.job(workspace, new ReviewAssignmentId(reviewId, result.getPracticeId(), result.getItemId()));
        jdbc.update("""
                UPDATE review_job SET capture=jsonb_build_object('feedbackOutcomes',
                  jsonb_build_object('reader',jsonb_build_object('person',CAST(? AS bigint),
                    'place',CAST(? AS text),'outcome','FAILED')))
                WHERE workspace_id=? AND id=?
                """, person, place, workspace, job);
        jdbc.update("""
                UPDATE review SET feedback_writing='FAILED',
                  checks=jsonb_set(checks,'{workFeedbackFailed}',to_jsonb(CAST(? AS boolean)))
                WHERE workspace_id=? AND id=?
                """, "WORK".equals(place), workspace, reviewId);

        reviews.complete(workspace, reviewId, new ReviewCompletion(ReviewStatus.COMPLETE, null, now, now, true));

        assertThat(recorded(reviewId)).containsExactly("PERSON SILENT " + personal, "WORK SILENT " + work);
    }

    private void nameTheAuthorOfThePractice(long workspace, UUID reviewId) {
        jdbc.update(
                "UPDATE review_practice SET about='AUTHOR' WHERE workspace_id=? AND review_id=?", workspace, reviewId);
    }

    /** Only the practices that the review took up name the people who get a feedback record. */
    @Test
    void shouldKeepARecordOnlyForThePersonThatTheReviewTookUp() {
        var scenario = data.scenario();
        var pending = admissions.pending(scenario, Instant.now(), known(scenario.account()));
        var review = pending.review();
        jdbc.update("UPDATE review SET feedback_producer='LEGACY' WHERE id=?", review.getId());
        data.withheldAtCreation(scenario, review);
        data.freeze(
                review.getWorkspaceId(),
                review.getId(),
                known(data.member(review.getWorkspaceId())),
                AboutRole.ASSIGNEE);
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='COMPLETED',processing_status='DONE',completed_at=now() WHERE id=?",
                pending.jobId());
        var now = Instant.now();

        reviews.complete(
                review.getWorkspaceId(), review.getId(), new ReviewCompletion(ReviewStatus.COMPLETE, null, now, now));

        assertThat(recorded(review.getId()))
                .containsExactly("PERSON SILENT REVIEW_NOT_FINISHED", "WORK SILENT REVIEW_NOT_FINISHED");
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT account_id FROM review_feedback WHERE review_id=? AND audience='PERSON'",
                                Long.class,
                                review.getId()))
                .isEqualTo(scenario.account().getId());
    }

    /** Links an identity, without which an account gets no record. */
    private long known(Account account) {
        long id = Objects.requireNonNull(account.getId());
        jdbc.update(
                "WITH provider AS (INSERT INTO identity_provider(type,server_url) VALUES ('GITLAB',?) RETURNING id)"
                        + " INSERT INTO identity(account_id,provider_id,provider_user_key,linked_via)"
                        + " SELECT ?,id,?,'MANUAL' FROM provider",
                "https://" + UUID.randomUUID() + ".example.test",
                id,
                Long.toString(id));
        return id;
    }

    /** What the review left as records of its feedback: the audience, the state and the reason. */
    private static List<@Nullable String> recorded(UUID review) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT concat_ws(' ', audience, state, reason) FROM review_feedback WHERE review_id=?"
                                + " ORDER BY audience",
                        String.class,
                        review);
    }

    /**
     * A deleted issue or repository removes the item while its review can still run (#5550). However the job ended, its
     * settlement must finish: retention and workspace removal wait for it. Selection never sees a draft practice, but its
     * trial settles the same.
     */
    @ParameterizedTest
    @CsvSource(
            nullValues = "-",
            value = {
                "ACTIVE, CANCELLED, -, CANCELLED/CANCELLED, WITHHELD/CANCELLED, FAILED",
                "ACTIVE, FAILED, -, PARTIAL/EXECUTION_FAILED, WITHHELD/EXECUTION_FAILED, FAILED",
                "ACTIVE, COMPLETED, BUDGET, PARTIAL/EXECUTION_INCOMPLETE, WITHHELD/BUDGET, DONE",
                "DRAFT, COMPLETED, BUDGET, PARTIAL/EXECUTION_INCOMPLETE, WITHHELD/BUDGET, DONE"
            })
    void shouldSettleAReviewWhoseItemWasRemoved(
            String practiceState,
            String jobStatus,
            @Nullable String nonResult,
            String ended,
            String practice,
            String processing) {
        var scenario = data.scenario();
        var pending = admissions.pending(scenario, Instant.now(), null);
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status=?,processing_status='NONE',cancellation_reason=NULL,started_at=now(),"
                        + "execution_started_at=now(),completed_at=now() WHERE id=?",
                jobStatus,
                pending.jobId());
        if (nonResult != null)
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET capture=CAST(? AS jsonb),admission_attempt=0,admission_digest=? WHERE id=?",
                    "{\"nonResults\":[{\"practiceSlug\":\""
                            + scenario.practice().getSlug() + "\",\"reason\":\"" + nonResult + "\"}]}",
                    "a".repeat(64),
                    pending.jobId());
        jdbc.queryForList(
                "SELECT item_end(workspace_id,id,now()) FROM item WHERE id=?",
                pending.review().getItemId());
        // The runtime is a mock here. Settlement withholds a practice only for an unsettled job, and closes the review
        // only after the job settled, so both checks read the job row.
        long workspace = pending.review().getWorkspaceId();
        var reviewId = pending.review().getId();
        doAnswer(ignored -> runtimeRows.unsettledJobIds(workspace, reviewId))
                .when(runtime)
                .unsettledJobIds(workspace, reviewId);
        jdbc.update(
                "UPDATE practice SET state=? WHERE id=?",
                practiceState,
                scenario.practice().getId());

        ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
        completion.tick();

        assertThat(jdbc.queryForObject(
                        "SELECT processing_status FROM review_job WHERE id=?", String.class, pending.jobId()))
                .isEqualTo(processing);
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE id=?",
                        String.class,
                        pending.review().getId()))
                .isEqualTo(ended);
        assertThat(jdbc.queryForObject(
                        "SELECT state||'/'||reason FROM review_item WHERE review_id=?",
                        String.class,
                        pending.review().getId()))
                .isEqualTo(practice);
    }

    private void assertClosedWithheld(ReviewAdmissionData.Pending pending, String reason) {
        var id = pending.review().getId();
        assertThat(jdbc.queryForObject("SELECT status FROM review WHERE id=?", String.class, id))
                .isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject(
                        "SELECT status||':'||COALESCE(reason,'-') FROM review_practice WHERE review_id=?",
                        String.class,
                        id))
                .isEqualTo("WITHHELD:" + reason);
        assertThat(jdbc.queryForObject(
                        "SELECT state||':'||COALESCE(reason,'-') FROM review_item WHERE review_id=?", String.class, id))
                .isEqualTo("WITHHELD:" + reason);
    }
}

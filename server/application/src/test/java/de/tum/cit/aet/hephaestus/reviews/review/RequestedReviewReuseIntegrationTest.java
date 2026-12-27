package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceStatementInspector;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeMeanings;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceiptStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** A requested review keeps the result of a practice whose version and captured sources are unchanged. */
class RequestedReviewReuseIntegrationTest extends BaseIntegrationTest {
    // The doubles of ScanReportIntegrationTest, which tests the scan side of this reuse: both share one Spring context.
    @MockitoBean
    PersonIdentityResolver people;

    @MockitoSpyBean
    WorkspaceStatementInspector statements;

    @MockitoBean
    EvidenceAuthorization authorization;

    @MockitoBean
    ReviewRuntimeQuery runtime;

    @MockitoBean
    ReviewModelBindings models;

    @MockitoBean
    ReviewBudget budget;

    @MockitoBean
    HistoryCustodyQuery custody;

    @MockitoBean
    ReviewAttemptGuard ownership;

    private static final String SAME = "a".repeat(64);

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ReviewAssignmentStore store;

    @Autowired
    ReusedResultQuery reusedResults;

    @Autowired
    ReviewItemRepository memberships;

    @Autowired
    ReviewItemCustody custodies;

    @Autowired
    ReviewPracticeRepository assignments;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticeMeanings meanings;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @MockitoSpyBean
    ProductItemQuery productItems;

    private static final SourceKind CORE = new SourceKind("scm.pull-request.core");
    private static final SourceKind COMMENTS = new SourceKind("scm.pull-request.comments");

    private ReviewIntegrationData.Scenario scenario;
    private Result earlier;

    @BeforeEach
    void anEarlierReviewRecordedAResult() {
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)));
        databaseTestUtils.cleanDatabase();
        when(authorization.permits(anyLong(), any(), any())).thenReturn(true);
        scenario = data.scenario();
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(CORE, SAME), null))
                .when(productItems)
                .read(any(), any(), any(), isNull());
        var recordedAt = Instant.now().minusSeconds(120);
        earlier = data.result(
                scenario,
                ResultOutcome.MET,
                recordedAt,
                recordedAt,
                "item-version-" + UUID.randomUUID(),
                new HostCoverage(
                        true,
                        List.of(),
                        1,
                        0,
                        0,
                        List.of(new ReadReceipt(
                                new SourceKind("scm.pull-request.diff"),
                                "inputs/diff",
                                "file",
                                "commit",
                                ReadReceiptStatus.COMPLETE,
                                SAME,
                                null,
                                null,
                                null,
                                null))));
        jdbc.update("UPDATE review_item SET job_id=? WHERE review_id=?", data.job(earlier), earlier.getReviewId());
        jdbc.update(
                "UPDATE review_practice SET capture_decision=CAST(? AS jsonb) WHERE review_id=?",
                json.writeValueAsString(Map.of(ReviewCaptureDecision.SOURCE_FINGERPRINTS, Map.of(CORE.value(), SAME))),
                earlier.getReviewId());
    }

    private ReviewAdmissionData.Pending requested(ReviewOrigin origin) {
        return requested(origin, Objects.requireNonNull(earlier.getItemVersion()));
    }

    private ReviewAdmissionData.Pending requested(ReviewOrigin origin, String version) {
        var pending =
                admissions.pending(scenario, Instant.now(), scenario.account().getId(), version);
        admissions.running(pending, 0);
        when(runtime.runtime(pending.review().getWorkspaceId(), pending.review().getId()))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        pending.jobId(),
                        ReviewJobStatus.RUNNING,
                        0,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        null,
                        "test-trace")))));
        if (origin == ReviewOrigin.EVENT) {
            var event = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by,state,decided_at)"
                            + " VALUES(?,?,?,'scm.pull_request.opened',?,now(),'WEBHOOK','STARTED',now())",
                    event,
                    pending.review().getWorkspaceId(),
                    pending.review().getItemId(),
                    pending.review().getItemVersion());
            jdbc.update(
                    "UPDATE review SET origin='EVENT', requested_by_id=NULL, event_id=? WHERE id=?",
                    event,
                    pending.review().getId());
        }
        return pending;
    }

    private Set<Long> capture(ReviewAdmissionData.Pending pending, @Nullable String digest) {
        return captureSources(pending, digest == null ? Map.of() : Map.of(CORE, digest));
    }

    private Set<Long> captureSources(ReviewAdmissionData.Pending pending, Map<SourceKind, String> sources) {
        var facts = json.createObjectNode();
        var fingerprints = facts.putObject(ReviewCaptureDecision.SOURCE_FINGERPRINTS);
        sources.forEach((kind, value) -> fingerprints.put(kind.value(), value));
        return store.capture(
                pending.review().getWorkspaceId(),
                pending.review().getId(),
                pending.jobId(),
                0,
                List.of(new ReviewCaptureDecision(
                        scenario.practice().getId(), ReviewPracticeStatus.READY, null, facts)));
    }

    private void assertMeasures(ReviewAdmissionData.Pending pending, Set<Long> reused) {
        assertThat(reused).isEmpty();
        var member = memberships
                .findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(
                        pending.review().getWorkspaceId(), pending.review().getId())
                .getFirst();
        assertThat(member.getState()).isEqualTo(ReviewItemState.LISTED);
        assertThat(member.getResultId()).isNull();
    }

    @Test
    void shouldKeepTheCurrentResultWhenItsCaptureReadTheSameSources() {
        var pending = requested(ReviewOrigin.REQUEST);

        assertThat(capture(pending, SAME)).containsExactly(scenario.practice().getId());

        long workspace = pending.review().getWorkspaceId();
        var member = memberships
                .findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(
                        workspace, pending.review().getId())
                .getFirst();
        assertThat(member.getState()).isEqualTo(ReviewItemState.REUSED);
        assertThat(member.getResultId()).isEqualTo(earlier.getId());
        assertThat(assignments
                        .findByWorkspaceIdAndReviewIdAndPracticeId(
                                workspace,
                                pending.review().getId(),
                                scenario.practice().getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ReviewPracticeStatus.DONE);
        // It remains the earlier review's result: this review recorded nothing new.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM result WHERE review_id=?",
                        Long.class,
                        pending.review().getId()))
                .isZero();
        assertThat(reusedResults.of(workspace, pending.review().getId()))
                .extracting(Result::getId)
                .containsExactly(earlier.getId());
    }

    /** The planner pins no model for such a practice, whatever the review model is ({@link ReviewPlanner}). */
    @Test
    void shouldKeepTheResultOfAPracticeWithoutAModel() {
        var pending = requested(ReviewOrigin.REQUEST);
        pinModels(earlier.getReviewId(), "[]");
        pinModels(pending.review().getId(), "[]");

        assertThat(capture(pending, SAME)).containsExactly(scenario.practice().getId());
    }

    private void pinModels(UUID review, String models) {
        jdbc.update("""
            UPDATE review_practice
            SET method=jsonb_build_object('epoch',1,'modelDigest',review_model_digest(m.models),'models',m.models)
            FROM (SELECT CAST(? AS jsonb) AS models) m WHERE review_id=?
            """, models, review);
    }

    /** So a reused result is open or closed to each reader as the original is. */
    @Test
    void shouldKeepWhatTheRecordSaysOfEachPersonWhenItReusesAResult() {
        var copy = new PersonCopyIdentity("GITHUB", "https://github.com", "1", null);
        var recorded = new HistoryCustody(
                true,
                false,
                List.of(
                        copy.withMadeChange(true),
                        new PersonCopyIdentity("GITHUB", "https://github.com", "2", null).withMadeChange(false),
                        new PersonCopyIdentity("GITHUB", "https://github.com", "3", null).named()),
                List.of(),
                List.of());
        var job = jdbc.queryForObject(
                "SELECT job_id FROM review_item WHERE review_id=?", UUID.class, earlier.getReviewId());
        when(custody.find(earlier.getWorkspaceId(), List.of(job))).thenReturn(recorded);
        var pending = requested(ReviewOrigin.REQUEST);

        assertThat(capture(pending, SAME)).containsExactly(scenario.practice().getId());

        var member = memberships
                .findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(
                        pending.review().getWorkspaceId(), pending.review().getId())
                .getFirst();
        assertThat(custodies.read(member)).contains(recorded);
    }

    @Test
    void shouldMeasureAgainWhenASourceChangedAtTheSameVersion() {
        var pending = requested(ReviewOrigin.REQUEST);
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(CORE, "b".repeat(64)), null))
                .when(productItems)
                .read(any(), any(), any(), isNull());
        assertMeasures(pending, capture(pending, "b".repeat(64)));
    }

    @Test
    void shouldMeasureAgainWhenAnAdditionalReadableSourceChanged() {
        jdbc.update(
                "UPDATE review_practice SET capture_decision=?::jsonb WHERE review_id=?",
                json.writeValueAsString(Map.of(
                        ReviewCaptureDecision.SOURCE_FINGERPRINTS,
                        Map.of(CORE.value(), SAME, COMMENTS.value(), "b".repeat(64)))),
                earlier.getReviewId());
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(CORE, SAME, COMMENTS, "c".repeat(64)), null))
                .when(productItems)
                .read(any(), any(), any(), isNull());
        var pending = requested(ReviewOrigin.REQUEST);
        assertMeasures(pending, capture(pending, SAME));
        assertThat(jdbc.queryForObject(
                        "SELECT ended_at FROM result WHERE workspace_id=? AND id=?",
                        Timestamp.class,
                        earlier.getWorkspaceId(),
                        earlier.getId()))
                .isNull();
    }

    @Test
    void shouldMeasureAgainWhenCurrentProofIsUnavailable() {
        doReturn(new ProductItemQuery.FingerprintRead(Map.of(), null))
                .when(productItems)
                .read(any(), any(), any(), isNull());
        var pending = requested(ReviewOrigin.REQUEST);
        assertMeasures(pending, capture(pending, SAME));
    }

    @Test
    void shouldMeasureAgainWhenTheRequestedCaptureCanReadAnAdditionalSource() {
        var pending = requested(ReviewOrigin.REQUEST);
        assertMeasures(pending, captureSources(pending, Map.of(CORE, SAME, COMMENTS, "b".repeat(64))));
    }

    @Test
    void shouldMeasureAgainWhenTheRequestedCaptureDiffersFromTheStoredCurrentObservation() {
        var pending = requested(ReviewOrigin.REQUEST);
        assertMeasures(pending, capture(pending, "b".repeat(64)));
    }

    @Test
    void shouldMeasureAgainWhenTheRequestedCaptureHasNoReadableProof() {
        var pending = requested(ReviewOrigin.REQUEST);
        assertMeasures(pending, capture(pending, null));
    }

    @Test
    void shouldKeepAnUnchangedFootprintAtADifferentItemVersion() {
        var pending = requested(ReviewOrigin.REQUEST, "another-version");
        assertThat(capture(pending, SAME)).containsExactly(scenario.practice().getId());
        assertThat(memberships
                        .findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(
                                pending.review().getWorkspaceId(),
                                pending.review().getId())
                        .getFirst()
                        .getResultId())
                .isEqualTo(earlier.getId());
    }

    @Test
    void shouldMeasureAgainWhenTheEarlierCaptureRecordedNoFingerprints() {
        jdbc.update("UPDATE review_practice SET capture_decision='{}'::jsonb WHERE review_id=?", earlier.getReviewId());
        var pending = requested(ReviewOrigin.REQUEST);

        assertMeasures(pending, capture(pending, SAME));
    }

    @Test
    void shouldMeasureAgainWhenOnlyTheCheckWasCorrected() {
        long workspace = earlier.getWorkspaceId();
        long checked = Objects.requireNonNull(earlier.getPracticeVersionId());
        var corrected = versions.append(
                scenario.practice(),
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.definition(), "Follow linked issues too."),
                null);
        long latest = Objects.requireNonNull(corrected.getId());
        // No writer can keep a key across two digests yet, so the test sets it past the guard.
        transactions.executeWithoutResult(ignored -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            jdbc.update(
                    "UPDATE practice_version SET meaning_key=? WHERE id=? AND workspace_id=?",
                    checked,
                    latest,
                    workspace);
        });
        assertThat(meanings.withCurrentMeaning(workspace, Set.of(checked, latest)))
                .containsExactlyInAnyOrder(checked, latest);
        var pending = requested(ReviewOrigin.REQUEST);

        assertMeasures(pending, capture(pending, SAME));
    }

    @Test
    void shouldMeasureAgainWhenTheResultEnded() {
        data.end(earlier, Instant.now());
        var pending = requested(ReviewOrigin.REQUEST);

        assertMeasures(pending, capture(pending, SAME));
    }

    @Test
    void shouldMeasureAgainWhenSomeoneMarkedTheResultIncorrect() {
        data.mark(
                earlier,
                ResultMarkKind.INCORRECT,
                Objects.requireNonNull(scenario.account().getId()));
        var pending = requested(ReviewOrigin.REQUEST);

        assertMeasures(pending, capture(pending, SAME));
    }

    @Test
    void shouldMeasureAgainOnAnOccasionEvenWhenNothingChanged() {
        var pending = requested(ReviewOrigin.EVENT);

        assertMeasures(pending, capture(pending, SAME));
    }
}

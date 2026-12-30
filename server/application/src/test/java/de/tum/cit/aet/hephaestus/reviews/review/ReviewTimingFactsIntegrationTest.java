package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.contract.WorkEvents;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemMergeTimeQuery;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

class ReviewTimingFactsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewTimingFactsQuery facts;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    ItemMergeTimeQuery mergeTimes;

    @MockitoBean
    ReviewRuntimeQuery runtime;

    @MockitoBean
    ReviewModelBindings models;

    @MockitoBean
    ReviewBudget budget;

    @MockitoBean
    ReviewAttemptGuard ownership;

    @MockitoBean
    HistoryCustodyQuery custody;

    ReviewIntegrationData.Scenario scenario;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        when(mergeTimes.mergedAt(anyLong(), anyList())).thenReturn(Map.of());
    }

    @Test
    void shouldRetainEventDelayAndActualDomainMergeTime() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var result = data.result(scenario, ResultOutcome.MET, at);
        linkMergeEvent(result, result.getItemId(), "WEBHOOK", at.minusSeconds(30));
        when(mergeTimes.mergedAt(anyLong(), anyList()))
                .thenReturn(Map.of(scenario.item().getId(), at.minusSeconds(30)));
        var timeline = facts.timelines(result.getWorkspaceId(), List.of(result.getReviewId()))
                .getFirst();
        assertThat(timeline.eventAt()).isEqualTo(at.minusSeconds(30));
        assertThat(timeline.mergedAt()).isEqualTo(at.minusSeconds(30));
        assertThat(timeline.firstAutomaticPostedAt()).isNull();
        var aggregate = facts.facts(
                result.getWorkspaceId(), List.of(result.getReviewId()), at.minusSeconds(60), at.plusSeconds(60));
        assertThat(aggregate.asked()).isZero();
        assertThat(aggregate.finishedAsked()).isEqualTo(30);
        assertThat(aggregate.finishedAskedReviews()).containsExactly(result.getReviewId());
        assertThat(aggregate.finishedAfterMerge()).containsExactly(result.getReviewId());
        assertThat(aggregate.finishedAfterMergeStartedByMerge()).containsExactly(result.getReviewId());
    }

    @Test
    void shouldKeepProviderTimeUnknownWhenSyncObservedTheCurrentRevision() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var result = data.result(scenario, ResultOutcome.MET, at);
        linkMergeEvent(result, result.getItemId(), "SYNC", at.minusSeconds(30));
        jdbc.sql("UPDATE item_event SET stop_reason='TIME_UNKNOWN' WHERE workspace_id=:ws AND item_id=:item")
                .param("ws", result.getWorkspaceId())
                .param("item", result.getItemId())
                .update();
        assertThat(facts.timelines(result.getWorkspaceId(), List.of(result.getReviewId()))
                        .getFirst()
                        .eventAt())
                .isNull();
    }

    @Test
    void shouldKeepTheMergeButOmitTheTimeOfABackfill() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var result = data.result(scenario, ResultOutcome.MET, at);
        linkMergeEvent(result, result.getItemId(), "BACKFILL", at.minusSeconds(30));
        var backfilled = facts.timelines(result.getWorkspaceId(), List.of(result.getReviewId()))
                .getFirst();
        assertThat(backfilled.eventAt()).isNull();
        assertThat(backfilled.startedByMerge()).isTrue();
    }

    @Test
    void shouldIgnoreTheMergeOfAnotherItemInTheSameWorkspace() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var result = data.result(scenario, ResultOutcome.MET, at);
        var other = data.onOtherWork(scenario);
        linkMergeEvent(result, Objects.requireNonNull(other.item().getId()), "SYNC", at.minusSeconds(30));
        var timeline = facts.timelines(result.getWorkspaceId(), List.of(result.getReviewId()))
                .getFirst();
        assertThat(timeline.eventAt()).isNull();
        assertThat(timeline.startedByMerge()).isFalse();
    }

    private void linkMergeEvent(Result result, long itemId, String foundBy, Instant at) {
        var event = UUID.randomUUID();
        jdbc.sql("INSERT INTO"
                        + " item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)"
                        + " VALUES(:id,:ws,:item,'scm.pull_request.merged',:version,:at,:foundBy)")
                .param("id", event)
                .param("ws", scenario.workspace().getId())
                .param("item", itemId)
                .param("foundBy", foundBy)
                .param("at", Timestamp.from(at))
                .param("version", Objects.requireNonNull(result.getItemVersion()))
                .update();
        OccasionHistory.decide(event, "STARTED", null, null);
        jdbc.sql("UPDATE review SET origin='EVENT',requested_by_id=NULL,event_id=:event,ordered_at=:ordered"
                        + " WHERE workspace_id=:ws AND id=:id")
                .param("event", event)
                .param("ordered", Timestamp.from(at))
                .param("ws", result.getWorkspaceId())
                .param("id", result.getReviewId())
                .update();
    }

    @Test
    void shouldCountMergeWithholdingInTheFeedbackCreationWindow() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var result = data.result(scenario, ResultOutcome.MET, at.minusSeconds(3600));
        withheld(result.getReviewId(), at);
        withheld(result.getReviewId(), at.minusSeconds(60));
        var aggregate = facts.facts(result.getWorkspaceId(), List.of(), at, at.plusSeconds(60));
        assertThat(aggregate.feedbackWithheldAsMerged()).isOne();
    }

    @Test
    void shouldKeepUnknownEventTimeNullableAndRejectForeignTimelineRows() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        jdbc.sql("UPDATE review SET origin='EVENT',requested_by_id=NULL,event_id=NULL WHERE workspace_id=:ws"
                        + " AND id=:id")
                .param("ws", result.getWorkspaceId())
                .param("id", result.getReviewId())
                .update();
        assertThat(facts.timelines(result.getWorkspaceId(), List.of(result.getReviewId()))
                        .getFirst()
                        .eventAt())
                .isNull();
        assertThat(facts.timelines(result.getWorkspaceId() + 1, List.of(result.getReviewId())))
                .isEmpty();
    }

    @Test
    void shouldSelectTheRequestedReviewWindowWithoutDependingOnRuntimeRows() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var earlier = data.result(scenario, ResultOutcome.MET, at.minusSeconds(60));
        data.end(earlier, at.minusSeconds(1));
        var selected = data.result(scenario, ResultOutcome.NOT_MET, at);
        var foreign = data.scenario();
        data.result(foreign, ResultOutcome.MET, at);
        assertThat(facts.window(scenario.workspace().getId(), at, at.plusSeconds(60)))
                .extracting(row -> row.reviewId())
                .containsExactly(selected.getReviewId());
    }

    @Test
    void shouldUseTheFirstPracticePageDeliveryAndIgnoreEarlierConversationFeedback() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var result = data.result(scenario, ResultOutcome.NOT_MET, at);
        var rows = new BoardReviewRows(jdbc);
        var id = result.getReviewId();
        rows.feedbackAt(id, result, "CONVERSATION", "DELIVERED", null, true, at);
        rows.feedbackAt(id, result, "PRACTICE_PAGE", "DELIVERED", null, true, at.plusSeconds(120));
        rows.feedbackAt(id, result, "PRACTICE_PAGE", "DELIVERED", null, true, at.plusSeconds(60));

        assertThat(facts.timelines(result.getWorkspaceId(), List.of(id))
                        .getFirst()
                        .firstReadAt())
                .isEqualTo(at.plusSeconds(60));
    }

    @Test
    void shouldKeepTheHealthSnapshotWhenFeedbackArrivesDuringTiming(
            @Autowired ReviewHealthService health,
            @Autowired ReviewTimingRepository reviews,
            @Autowired ReviewFeedbackCounts feedback,
            @Autowired WorkItems items,
            @Autowired WorkEvents events) {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var result = data.result(scenario, ResultOutcome.NOT_MET, at);
        long ws = result.getWorkspaceId();
        var ids = List.of(result.getReviewId());
        when(models.models(anyLong(), any())).thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));
        when(runtime.queue(anyLong(), any(), anyInt(), any()))
                .thenReturn(new ReviewQueueSnapshot(at, 0, 1, at.minusSeconds(3600), 0, List.of(), 0, 0));
        // A separate connection commits a post after the timing query reads the review.
        var afterReviewRead = mock(ReviewTimingRepository.class);
        when(afterReviewRead.timelines(ws, ids)).thenAnswer(call -> {
            var rows = reviews.timelines(ws, ids);
            var writer = new BoardReviewRows(JdbcClient.create(PostgreSQLTestContainer.ownerJdbc()));
            var piece = writer.feedback(result.getReviewId(), result, "ON_WORK", "DELIVERED", null, true);
            writer.postedCopy(result, piece);
            return rows;
        });
        var timing = new ReviewTimingFactsQueryService(afterReviewRead, feedback, items, events, mergeTimes);
        when(runtime.timing(anyLong(), any(), any(), any())).thenAnswer(call -> {
            assertThat(timing.timelines(ws, ids).getFirst().firstAutomaticPostedAt())
                    .isNull();
            return new ReviewTimingSnapshot(Map.of(), null, null, 0, 0, 0, 0, 0, 0, 0);
        });

        health.health(
                WorkspaceContext.fromWorkspace(scenario.workspace(), null, null),
                Objects.requireNonNull(scenario.account().getId()));
        verify(runtime).timing(anyLong(), any(), any(), any());
        assertThat(facts.timelines(ws, ids).getFirst().firstAutomaticPostedAt()).isEqualTo(at);
    }

    /** An admin's approval decided when such feedback was posted, so its post is no post of the review on its own. */
    @Test
    void shouldLeaveOutFeedbackThatAnAdminApproved() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var automatic = endedReview(at);
        posted(automatic, "{}", at.plusSeconds(60));
        var approved = endedReview(at);
        posted(approved, """
                {"APPROVED":{"checks":[{"stage":"APPROVED","allowed":true,"reason":null,
                 "checkedAt":"2026-10-14T07:00:30Z","facts":{"admittedRolloutRevision":1,"evaluatedRolloutRevision":1,
                 "inScope":true,"evidenceAllowed":true,"modelAllowed":true,"deliveryEnabled":true,"incorrectBasis":false,
                 "currentVersion":true,"approvalCurrent":true,"writeStarted":false}}],
                 "evaluatedAt":"2026-10-14T07:00:30Z"}}""", at.plusSeconds(60));
        var markedByTheUpgrade = endedReview(at);
        posted(markedByTheUpgrade, """
                {"APPROVED":{"checks":[],"evaluatedAt":"2026-10-14T07:00:30.000000Z"}}""", at.plusSeconds(60));
        var both = endedReview(at);
        posted(both, """
                {"APPROVED":{"checks":[],"evaluatedAt":"2026-10-14T07:00:30.000000Z"}}""", at.plusSeconds(60));
        posted(both, "{}", at.plusSeconds(120));

        assertThat(facts.timelines(
                        scenario.workspace().getId(), List.of(automatic, approved, markedByTheUpgrade, both)))
                .extracting(fact -> fact.reviewId(), fact -> fact.firstAutomaticPostedAt())
                .containsExactlyInAnyOrder(
                        tuple(automatic, at.plusSeconds(60)),
                        tuple(approved, null),
                        tuple(markedByTheUpgrade, null),
                        tuple(both, at.plusSeconds(120)));
    }

    /** A review whose result has ended, because one lineage has only one current result. */
    private UUID endedReview(Instant at) {
        var result = data.result(scenario, ResultOutcome.MET, at);
        data.end(result, at.plusSeconds(1));
        return result.getReviewId();
    }

    private void posted(UUID reviewId, String checks, Instant at) {
        var id = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO"
                                + " feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,checks,created_at,delivered_at)"
                                + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK','DELIVERED',CAST(:checks AS jsonb),:at,:at)")
                .param("id", id)
                .param("ws", scenario.workspace().getId())
                .param("review", reviewId)
                .param("item", scenario.item().getId())
                .param("developer", scenario.account().getId())
                .param("checks", checks)
                .param("at", Timestamp.from(at))
                .update();
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_key,write_started_at,external_ref,posted_at) AS (
                 VALUES (CAST(:copy AS uuid),:ws,CAST(:id AS uuid),'SUMMARY',0,'POSTED',:key,CAST(:at AS timestamptz),:key,CAST(:at AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_key,write_started_at,external_ref,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_key,write_started_at,external_ref,posted_at FROM sample JOIN stored USING(id)
                """)
                .param("copy", UUID.randomUUID())
                .param("ws", scenario.workspace().getId())
                .param("id", id)
                .param("key", "copy-" + id)
                .param("at", Timestamp.from(at))
                .update();
    }

    private void withheld(UUID reviewId, Instant at) {
        jdbc.sql(
                        "INSERT INTO"
                                + " feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,stop_reason,created_at)"
                                + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK','WITHHELD','ITEM_MERGED',:at)")
                .param("id", UUID.randomUUID())
                .param("ws", scenario.workspace().getId())
                .param("review", reviewId)
                .param("item", scenario.item().getId())
                .param("developer", scenario.account().getId())
                .param("at", Timestamp.from(at))
                .update();
    }
}

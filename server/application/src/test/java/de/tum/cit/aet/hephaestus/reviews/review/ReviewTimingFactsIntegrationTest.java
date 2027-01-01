package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.spi.ItemMergeTimeQuery;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

class ReviewTimingFactsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewTimingFactsQuery facts;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient fixtureRows;

    @MockitoBean
    ItemMergeTimeQuery mergeTimes;

    @MockitoSpyBean
    ReviewFeedbackCounts feedback;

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
        var check = data.check(scenario, CheckOutcome.MET, at);
        linkMergeEvent(check, check.getItemId(), "WEBHOOK", at.minusSeconds(30), false);
        when(mergeTimes.mergedAt(anyLong(), anyList()))
                .thenReturn(Map.of(scenario.item().getId(), at.minusSeconds(30)));
        var timeline = facts.timelines(check.getWorkspaceId(), List.of(check.getReviewId()))
                .getFirst();
        assertThat(timeline.eventAt()).isEqualTo(at.minusSeconds(30));
        assertThat(timeline.mergedAt()).isEqualTo(at.minusSeconds(30));
        assertThat(timeline.firstAutomaticPostedAt()).isNull();
        var aggregate = facts.facts(
                check.getWorkspaceId(), List.of(check.getReviewId()), at.minusSeconds(60), at.plusSeconds(60));
        assertThat(aggregate.asked()).isZero();
        assertThat(aggregate.finishedAsked()).isEqualTo(30);
        assertThat(aggregate.finishedAskedReviews()).containsExactly(check.getReviewId());
        assertThat(aggregate.finishedAfterMerge()).containsExactly(check.getReviewId());
        assertThat(aggregate.finishedAfterMergeStartedByMerge()).containsExactly(check.getReviewId());
    }

    @Test
    void shouldKeepProviderTimeUnknownWhenSyncObservedTheCurrentRevision() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var check = data.check(scenario, CheckOutcome.MET, at);
        linkMergeEvent(check, check.getItemId(), "SYNC", at.minusSeconds(30), true);
        assertThat(facts.timelines(check.getWorkspaceId(), List.of(check.getReviewId()))
                        .getFirst()
                        .eventAt())
                .isNull();
    }

    @Test
    void shouldKeepTheMergeButOmitTheTimeOfABackfill() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var check = data.check(scenario, CheckOutcome.MET, at);
        linkMergeEvent(check, check.getItemId(), "BACKFILL", at.minusSeconds(30), false);
        var backfilled = facts.timelines(check.getWorkspaceId(), List.of(check.getReviewId()))
                .getFirst();
        assertThat(backfilled.eventAt()).isNull();
        assertThat(backfilled.startedByMerge()).isTrue();
    }

    @Test
    void shouldIgnoreTheMergeOfAnotherItemInTheSameWorkspace() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var check = data.check(scenario, CheckOutcome.MET, at);
        var other = data.onOtherWork(scenario);
        linkMergeEvent(check, Objects.requireNonNull(other.item().getId()), "SYNC", at.minusSeconds(30), false);
        var timeline = facts.timelines(check.getWorkspaceId(), List.of(check.getReviewId()))
                .getFirst();
        assertThat(timeline.eventAt()).isNull();
        assertThat(timeline.startedByMerge()).isFalse();
    }

    private void linkMergeEvent(ReviewCheck check, long itemId, String foundBy, Instant at, boolean timeUnknown) {
        var event = UUID.randomUUID();
        fixtureRows
                .sql(
                        "INSERT INTO"
                                + " item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by,stop_reason)"
                                + " VALUES(:id,:ws,:item,'github.pull_request.merged',:version,:at,:foundBy, CASE WHEN :unknown THEN 'TIME_UNKNOWN' END)")
                .param("id", event)
                .param("ws", scenario.workspace().getId())
                .param("item", itemId)
                .param("foundBy", foundBy)
                .param("unknown", timeUnknown)
                .param("at", Timestamp.from(at))
                .param("version", Objects.requireNonNull(check.getRevision()))
                .update();
        OccasionHistory.decide(event, "STARTED", null, null);
        fixtureRows
                .sql("UPDATE review SET origin='EVENT',requested_by_id=NULL,event_id=:event,ordered_at=:ordered"
                        + " WHERE workspace_id=:ws AND id=:id")
                .param("event", event)
                .param("ordered", Timestamp.from(at))
                .param("ws", check.getWorkspaceId())
                .param("id", check.getReviewId())
                .update();
    }

    @Test
    void shouldCountMergeWithholdingInTheFeedbackCreationWindow() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var check = data.check(scenario, CheckOutcome.MET, at.minusSeconds(3600));
        withheld(check.getReviewId(), at);
        withheld(check.getReviewId(), at.minusSeconds(60));
        var aggregate = facts.facts(check.getWorkspaceId(), List.of(), at, at.plusSeconds(60));
        assertThat(aggregate.feedbackWithheldAsMerged()).isOne();
    }

    @Test
    void shouldKeepUnknownEventTimeNullableAndRejectForeignTimelineRows() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        fixtureRows
                .sql("UPDATE review SET origin='EVENT',requested_by_id=NULL,event_id=NULL WHERE workspace_id=:ws"
                        + " AND id=:id")
                .param("ws", check.getWorkspaceId())
                .param("id", check.getReviewId())
                .update();
        assertThat(facts.timelines(check.getWorkspaceId(), List.of(check.getReviewId()))
                        .getFirst()
                        .eventAt())
                .isNull();
        assertThat(facts.timelines(check.getWorkspaceId() + 1, List.of(check.getReviewId())))
                .isEmpty();
    }

    @Test
    void shouldSelectTheRequestedReviewWindowWithoutDependingOnRuntimeRows() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        data.check(scenario, CheckOutcome.MET, at.minusSeconds(60));
        var selected = data.check(scenario, CheckOutcome.NOT_MET, at);
        var foreign = data.scenario();
        data.check(foreign, CheckOutcome.MET, at);
        assertThat(facts.window(scenario.workspace().getId(), at, at.plusSeconds(60)))
                .extracting(row -> row.reviewId())
                .containsExactly(selected.getReviewId());
    }

    @Test
    void shouldUseTheFirstPracticePageDeliveryAndIgnoreEarlierConversationFeedback() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var check = data.check(scenario, CheckOutcome.NOT_MET, at);
        var rows = new BoardReviewRows(jdbc);
        var id = check.getReviewId();
        rows.feedbackAt(id, check, "CONVERSATION", "DELIVERED", null, true, at);
        rows.feedbackAt(id, check, "PRACTICE_PAGE", "DELIVERED", null, true, at.plusSeconds(120));
        rows.feedbackAt(id, check, "PRACTICE_PAGE", "DELIVERED", null, true, at.plusSeconds(60));

        assertThat(facts.timelines(check.getWorkspaceId(), List.of(id))
                        .getFirst()
                        .firstReadAt())
                .isEqualTo(at.plusSeconds(60));
    }

    @Test
    void shouldKeepTheTimingSnapshotWhenFeedbackArrivesAfterTheReviewRead() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var check = data.check(scenario, CheckOutcome.NOT_MET, at);
        long ws = check.getWorkspaceId();
        var ids = List.of(check.getReviewId());
        // A separate connection commits a post between the review and feedback reads.
        doAnswer(call -> {
                    var writer = new BoardReviewRows(JdbcClient.create(PostgreSQLTestContainer.ownerJdbc()));
                    var piece = writer.feedback(check.getReviewId(), check, "ON_WORK", "DELIVERED", null, true);
                    writer.postedCopy(check, piece);
                    return call.callRealMethod();
                })
                .doCallRealMethod()
                .when(feedback)
                .firstTimes(ws, ids);

        var measured = facts.measured(ws, at, at.plusSeconds(60));
        assertThat(measured.timelines()).singleElement().satisfies(row -> {
            assertThat(row.reviewId()).isEqualTo(check.getReviewId());
            assertThat(row.firstAutomaticPostedAt()).isNull();
        });
        assertThat(facts.timelines(ws, ids).getFirst().firstAutomaticPostedAt()).isEqualTo(at);
    }

    /** An admin's approval decided when such feedback was posted, so its post is no post of the review on its own. */
    @Test
    void shouldLeaveOutFeedbackThatAnAdminApproved() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var automatic = review(at);
        posted(automatic, "{}", at.plusSeconds(60));
        var approved = review(at);
        posted(approved, """
                {"APPROVED":{"checks":[{"stage":"APPROVED","allowed":true,"reason":null,
                 "checkedAt":"2026-10-14T07:00:30Z","facts":{"admittedRolloutRevision":1,"evaluatedRolloutRevision":1,
                 "inScope":true,"evidenceAllowed":true,"modelAllowed":true,"deliveryEnabled":true,"incorrectBasis":false,
                 "currentVersion":true,"approvalCurrent":true,"writeStarted":false}}],
                 "evaluatedAt":"2026-10-14T07:00:30Z"}}""", at.plusSeconds(60));
        var markedByTheUpgrade = review(at);
        posted(markedByTheUpgrade, """
                {"APPROVED":{"checks":[],"evaluatedAt":"2026-10-14T07:00:30.000000Z"}}""", at.plusSeconds(60));
        var both = review(at);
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

    private UUID review(Instant at) {
        return data.check(scenario, CheckOutcome.MET, at).getReviewId();
    }

    private void posted(UUID reviewId, String checks, Instant at) {
        var id = UUID.randomUUID();
        fixtureRows
                .sql(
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
        fixtureRows
                .sql(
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

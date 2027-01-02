package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemMergeTimeQuery;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewTimingFactsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewTimingFactsQuery facts;

    @Autowired
    @FixtureSql.Rows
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
        facts = fixtureSql.asWorkspaceCaller(facts);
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
                                + " VALUES(:id,:ws,:item,'merged',:version,:at,:foundBy, CASE WHEN :unknown THEN 'TIME_UNKNOWN' END)")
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
    void shouldNotTimeACommentOnAPersonalReview() {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var check = data.check(scenario, CheckOutcome.NOT_MET, at);
        data.commentAt(check, at.plusSeconds(10));
        assertThat(facts.timelines(check.getWorkspaceId(), List.of(check.getReviewId()))
                        .getFirst()
                        .firstAutomaticPostedAt())
                .isNull();
    }

    @Test
    void shouldKeepTheTimingSnapshotWhenFeedbackArrivesAfterTheReviewRead(
            @Autowired PlatformTransactionManager transactions) {
        var at = Instant.parse("2026-10-14T07:00:00Z");
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, at);
        long ws = check.getWorkspaceId();
        var ids = List.of(check.getReviewId());
        // A separate connection commits a post between the review and feedback reads.
        doAnswer(call -> {
                    var writer = new TransactionTemplate(transactions);
                    writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                    writer.executeWithoutResult(status -> data.commentAt(check, at));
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
}

package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewCadence;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class ReviewBatchScopeIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewScheduleRepository schedules;

    @Autowired
    ReviewScheduleBatchOpener opener;

    @Autowired
    JdbcClient jdbc;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    @Autowired
    ReviewBatchRepository batches;

    @Autowired
    ReviewBatchTargetRepository targets;

    @Autowired
    ReviewBatchScopeQuery scope;

    @Test
    void frozenTargetsIgnoreItemsAddedLater() {
        var r = data.result(scenario, ResultOutcome.MET, Instant.now());
        var batch = batches.saveAndFlush(ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(r.getWorkspaceId())
                .kind("scm.pull_request")
                .origin(ReviewBatchOrigin.BACKFILL)
                .fromAt(Instant.now().minusSeconds(60))
                .toAt(Instant.now())
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build());
        targets.saveAndFlush(new ReviewBatchTarget(batch.getId(), r.getItemId(), r.getWorkspaceId()));
        assertThat(scope.next(r.getWorkspaceId(), batch.getId(), null, 20)).containsExactly(r.getItemId());
        assertThat(scope.next(r.getWorkspaceId(), batch.getId(), r.getItemId(), 20))
                .isEmpty();
    }

    @Test
    void shouldOpenAScheduledBatchWhenTheWindowContainsAPullRequest() {
        var now = Instant.now();
        long workspaceId = scenario.workspace().getId();
        var event = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
                VALUES(:id,:workspaceId,:itemId,'scm.pull_request.opened',:version,:at,'WEBHOOK')
                """)
                .param("id", event)
                .param("workspaceId", workspaceId)
                .param("itemId", scenario.item().getId())
                .param("version", "scm.pull_request:v1:" + scenario.item().getId())
                .param("at", Timestamp.from(now.minusSeconds(1)))
                .update();
        OccasionHistory.decide(event, "STARTED", null, null);
        var next = schedules.saveAndFlush(ReviewSchedule.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .kind("scm.pull_request")
                .cadence(ReviewCadence.DAILY)
                .lookbackDays(1)
                .nextRunAt(now)
                .createdAt(now)
                .updatedAt(now)
                .build());
        assertThat(opener.openDueRun(next.getId(), now)).isEqualTo(ReviewScheduleOutcome.OPENED);
    }

    @Test
    void unknownAndForeignBatchHasNoTargets() {
        assertThat(scope.next(scenario.workspace().getId(), UUID.randomUUID(), null, 20))
                .isEmpty();
    }
}

package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ReviewBatchScopeIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        batches = fixtureSql.asWorkspaceCaller(batches);
        targets = fixtureSql.asWorkspaceCaller(targets);
        scope = fixtureSql.asWorkspaceCaller(scope);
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
        var r = data.check(scenario, CheckOutcome.MET, Instant.now());
        var batch = batches.saveAndFlush(ReviewBatch.builder()
                .id(UUID.randomUUID())
                .workspaceId(r.getWorkspaceId())
                .kind("github.pull_request")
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
    void unknownAndForeignBatchHasNoTargets() {
        assertThat(scope.next(scenario.workspace().getId(), UUID.randomUUID(), null, 20))
                .isEmpty();
    }
}

package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class ReviewJobRefusalIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldFailOnlyTheOwningAttemptWhenItIsRefused() {
        databaseTestUtils.cleanDatabase();
        var job = new ReviewJob();
        RuntimeJobTestData.initialize(
                job,
                workspaces
                        .save(TestEntities.activeWorkspace(Unique.name("execution-refusal")))
                        .getId());

        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setConfigSnapshot(mapper.createObjectNode());
        job.keepReport(mapper.createObjectNode().put("rawOutput", "{}"), MeasuredStatus.FAILED, "An earlier error.");
        var id = jobs.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job)).getId();
        var outcome = RefusalOutcome.WORKSPACE_REFUSED;
        var details = mapper.createObjectNode().put("reasonCode", "WORKSPACE_BUDGET_EXCEEDED");
        Integer refused = transactions.execute(
                status -> jobs.transitionToRefused(id, UUID.randomUUID(), 0, Instant.now(), outcome, details));
        assertThat(refused).isZero();
        Integer stale = transactions.execute(
                status -> jobs.transitionToRefused(id, job.getRunId(), 1, Instant.now(), outcome, details));
        assertThat(stale).isZero();
        // The run ends with its job, as the executor's refusal ends it.
        Integer settled = transactions.execute(status -> {
            int ended = jobs.transitionToRefused(id, job.getRunId(), 0, Instant.now(), outcome, details);
            RuntimeJobTestData.agree(jdbc, id);
            return ended;
        });
        assertThat(settled).isEqualTo(1);
        var saved = jobs.findById(id).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(saved.getProcessingStatus()).isEqualTo(ProcessingStatus.NONE);
        assertThat(saved.getCompletedAt()).isNotNull();
        assertThat(saved.getExecutionStartedAt()).isNull();
        assertThat(saved.getOutcome()).isEqualTo(outcome);
        assertThat(saved.getOutput()).isEqualTo(details);
        assertThat(saved.getMeasuredStatus()).isNull();
        assertThat(saved.getMeasuredError()).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM result WHERE workspace_id=? AND review_id=?)",
                        Boolean.class,
                        job.getWorkspaceId(),
                        job.getReviewId()))
                .isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM feedback WHERE workspace_id=? AND review_id=?)",
                        Boolean.class,
                        job.getWorkspaceId(),
                        job.getReviewId()))
                .isFalse();
    }
}

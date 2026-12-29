package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedCopies;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

class ReviewJobRetentionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ReviewJobRepository jobRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate runtimeJdbc;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Test
    @Transactional
    void shouldKeepUnsettledJobsAndStripThenDeleteOnlySettledOnes() {
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("payload-retention"));
        var pending = oldTerminalJob(workspace);
        pending.setProcessingStatus(ProcessingStatus.PENDING);
        ReviewJobFixtures.storedReport(pending, objectMapper.createObjectNode().put("receipt", "needed"));
        var unsettled = oldTerminalJob(workspace);
        unsettled.setProcessingStatus(ProcessingStatus.NONE);
        ReviewJobFixtures.storedReport(
                unsettled, objectMapper.createObjectNode().put("receipt", "not yet settled"));
        var finished = oldTerminalJob(workspace);
        ReviewJobFixtures.storedReport(finished, objectMapper.createObjectNode().put("receipt", "delivered"));
        var refused = oldTerminalJob(workspace);
        refused.dropReport(RefusalOutcome.AUTHORITY_CHANGED);
        jobRepository.saveAllAndFlush(List.of(pending, unsettled, finished, refused));
        owners.ofWorkspaceJob(workspace.getId());
        var keptCopy = CapturedCopies.store(runtimeJdbc, workspace.getId(), pending.getId());
        CapturedCopies.store(runtimeJdbc, workspace.getId(), finished.getId());
        Instant cutoff = Instant.now().minus(Duration.ofDays(90));
        jobRepository.stripTerminalPayloads(cutoff, 500);
        assertThat(jobRepository.findById(pending.getId()).orElseThrow().getOutput())
                .isNotNull();
        assertThat(jobRepository.findById(unsettled.getId()).orElseThrow().getOutput())
                .isNotNull();
        assertThat(jobRepository.findById(finished.getId()).orElseThrow().getOutput())
                .isNull();
        assertThat(jobRepository.findById(refused.getId()).orElseThrow().getOutcome())
                .as("retention clears the outcome even when there is no output")
                .isNull();
        assertThat(jobRepository.deleteUnreferencedTerminalRowsOlderThan(cutoff, 500))
                .extracting(ReviewJobRepository.DeletedJob::getRunId)
                .contains(finished.getRunId())
                .doesNotContain(pending.getRunId(), unsettled.getRunId());
        assertThat(runtimeJdbc.queryForList(
                        "SELECT id FROM review_job WHERE id IN (?, ?, ?)",
                        UUID.class,
                        pending.getId(),
                        unsettled.getId(),
                        finished.getId()))
                .containsExactlyInAnyOrder(pending.getId(), unsettled.getId());
        assertThat(CapturedCopies.withFiles(runtimeJdbc, pending.getId(), finished.getId()))
                .as("the stored files go with their job, before its receipt is retired")
                .containsExactly(keptCopy);
    }

    @Test
    @Transactional
    void shouldBlockAPurgeUntilEveryEndedJobIsSettled() {
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("purge-unsettled"));
        var ended = oldJob(workspace, ReviewJobStatus.CANCELLED);
        ended.setCompletedAt(Instant.now().minus(Duration.ofDays(1)));
        ended = jobRepository.saveAndFlush(ended);
        assertThat(ended.getProcessingStatus()).isEqualTo(ProcessingStatus.NONE);

        assertThat(jobRepository.existsPurgeBlockingWork(workspace.getId())).isTrue();

        ended.setProcessingStatus(ProcessingStatus.FAILED);
        jobRepository.saveAndFlush(ended);
        assertThat(jobRepository.existsPurgeBlockingWork(workspace.getId())).isFalse();
    }

    private ReviewJob oldTerminalJob(Workspace workspace) {
        return oldJob(workspace, ReviewJobStatus.COMPLETED);
    }

    private ReviewJob oldJob(Workspace workspace, ReviewJobStatus status) {
        ReviewJob job = new ReviewJob();
        RuntimeJobTestData.initialize(job, workspace.getId());

        ReviewJobFixtures.withStatus(job, status);
        if (status == ReviewJobStatus.COMPLETED) {
            job.setProcessingStatus(ProcessingStatus.DONE);
            job.setCompletedAt(Instant.now().minus(Duration.ofDays(100)));
        }
        job.setConfigSnapshot(objectMapper.valueToTree(Map.of("model", "test")));
        return RuntimeJobTestData.persistParent(runtimeJdbc, job);
    }
}

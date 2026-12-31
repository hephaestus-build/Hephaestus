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
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
        jobRepository.saveAllAndFlush(List.of(pending, unsettled, finished, refused));
        runtimeJdbc.update("UPDATE review_job SET outcome = 'AUTHORITY_CHANGED' WHERE id = ?", refused.getId());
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
    void shouldDeleteTheCopiedFilesOfAnExpiredOrErasedCopyAndKeepTheOthers() {
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("input-retention"));
        var kept = oldTerminalJob(workspace);
        var expired = oldTerminalJob(workspace);
        var erased = oldTerminalJob(workspace);
        jobRepository.saveAllAndFlush(List.of(kept, expired, erased));
        owners.ofWorkspaceJob(workspace.getId());
        var now = Instant.now();
        var keptCopy = copyUntil(workspace, kept, now.plus(Duration.ofDays(1)));
        copyUntil(workspace, expired, now.minus(Duration.ofDays(1)));
        var erasedCopy = copyUntil(workspace, erased, now.plus(Duration.ofDays(1)));
        runtimeJdbc.update("UPDATE person_evidence_copy SET state='ERASED' WHERE id=?", erasedCopy);

        jobRepository.deleteExpiredInputs(now, 500);

        assertThat(CapturedCopies.withFiles(runtimeJdbc, kept.getId(), expired.getId(), erased.getId()))
                .containsExactly(keptCopy);
    }

    private UUID copyUntil(Workspace workspace, ReviewJob job, Instant expiresAt) {
        var copy = CapturedCopies.store(runtimeJdbc, workspace.getId(), job.getId());
        runtimeJdbc.update(
                "UPDATE person_evidence_copy SET payload=jsonb_build_object('copy',jsonb_build_object('expiresAt',?::text))"
                        + " WHERE id=?",
                expiresAt.toString(),
                copy);
        return copy;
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

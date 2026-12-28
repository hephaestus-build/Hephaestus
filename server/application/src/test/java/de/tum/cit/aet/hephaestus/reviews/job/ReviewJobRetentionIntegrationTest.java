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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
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
    private ReviewCompositionBasisRepository basisRepository;

    @Autowired
    private JdbcTemplate runtimeJdbc;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Test
    @Transactional
    void removesOriginalCompositionInputsOnceNoWriterCanUseThem() {
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("basis-retention"));
        Workspace other = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("basis-other"));
        ReviewJob ended = oldTerminalJob(workspace);
        ReviewJob running = oldJob(workspace, ReviewJobStatus.RUNNING);
        ReviewJob expired = oldJob(workspace, ReviewJobStatus.RUNNING);
        jobRepository.saveAllAndFlush(List.of(ended, running, expired));
        Instant now = Instant.now();
        basisRepository.save(basis(ended, now.plus(Duration.ofHours(1))));
        basisRepository.save(basis(running, now.plus(Duration.ofHours(1))));
        basisRepository.save(basis(expired, now.minus(Duration.ofSeconds(1))));

        assertThat(basisRepository.deleteUnusable(now, 100)).isEqualTo(2);

        assertThat(basisRepository.findByWorkspaceIdAndJobId(workspace.getId(), running.getId()))
                .isPresent();
        assertThat(basisRepository.findByWorkspaceIdAndJobId(other.getId(), running.getId()))
                .isEmpty();
        assertThat(basisRepository.findByWorkspaceIdAndJobId(workspace.getId(), ended.getId()))
                .isEmpty();
        assertThat(basisRepository.findByWorkspaceIdAndJobId(workspace.getId(), expired.getId()))
                .isEmpty();
    }

    @Test
    @Transactional
    void shouldPreserveTheOriginalInputDigestThroughPostgresJsonb() {
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("basis-json"));
        ReviewJob job = jobRepository.saveAndFlush(oldTerminalJob(workspace));
        var original = Map.of(
                "z.md",
                "Original α\n".getBytes(StandardCharsets.UTF_8),
                "a.json",
                "{\"original\":true}".getBytes(StandardCharsets.UTF_8));
        var payload = objectMapper.createObjectNode();
        var files = payload.putObject("files");
        original.forEach((path, bytes) -> files.put(path, Base64.getEncoder().encodeToString(bytes)));
        var kept = basis(job, Instant.now().plus(Duration.ofHours(1)));
        kept.setPayload(payload);
        kept.setBasisDigest(ReviewCompositionBasis.digest(original));
        basisRepository.save(kept);
        var persistence = Objects.requireNonNull(entityManager);
        persistence.flush();
        persistence.clear();

        var reloaded = basisRepository
                .findByWorkspaceIdAndJobId(workspace.getId(), job.getId())
                .orElseThrow();
        var decoded = new TreeMap<String, byte[]>();
        reloaded.getPayload()
                .path("files")
                .properties()
                .forEach(entry -> decoded.put(
                        entry.getKey(),
                        Base64.getDecoder().decode(entry.getValue().asString())));
        assertThat(ReviewCompositionBasis.digest(decoded)).isEqualTo(kept.getBasisDigest());
        original.forEach((path, bytes) -> assertThat(decoded.get(path)).containsExactly(bytes));
    }

    @Test
    @Transactional
    void shouldLetGoOfACompletedJobsInputsWhenOnlyItsReadWasRecorded() {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("basis-read"));
        var job = jobRepository.saveAndFlush(oldTerminalJob(workspace));
        basisRepository.save(basis(job, Instant.now().plus(Duration.ofHours(1))));
        assertThat(basisRepository.appendTool(
                        workspace.getId(),
                        job.getId(),
                        "{\"attempt\":1,\"privateDestination\":\"PRACTICE_PAGE\",\"sources\":{}}"))
                .isOne();

        basisRepository.deleteUnusable(Instant.now(), 1000);

        assertThat(basisRepository.findTrace(workspace.getId(), job.getId())).isEmpty();
    }

    @Test
    @Transactional
    void shouldAppendEachToolCallToTheTraceAndLeaveTheRetainedFilesAsTheyWere() {
        Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("basis-trace"));
        ReviewJob job = jobRepository.saveAndFlush(oldTerminalJob(workspace));
        var original = Map.of("context/work.md", "Original α\n".getBytes(StandardCharsets.UTF_8));
        var payload = objectMapper.createObjectNode();
        var files = payload.putObject("files");
        original.forEach((path, bytes) -> files.put(path, Base64.getEncoder().encodeToString(bytes)));
        UUID staged = UUID.randomUUID();
        var copies = objectMapper.createArrayNode();
        copies.addObject().put("copyId", staged.toString()).put("attempt", 1);
        var kept = basis(job, Instant.now().plus(Duration.ofHours(1)));
        kept.setPayload(payload);
        kept.setCopies(copies);
        kept.setBasisDigest(ReviewCompositionBasis.digest(original));
        basisRepository.save(kept);
        var persistence = Objects.requireNonNull(entityManager);
        persistence.flush();
        persistence.clear();

        assertThat(basisRepository.findTrace(workspace.getId(), job.getId())).contains("[]");
        assertThat(basisRepository.appendTool(workspace.getId(), job.getId(), "{\"callId\":\"check\"}"))
                .isOne();
        assertThat(basisRepository.appendTool(workspace.getId(), job.getId(), "{\"callId\":\"publish\"}"))
                .isOne();
        persistence.clear();

        var reloaded = basisRepository
                .findByWorkspaceIdAndJobId(workspace.getId(), job.getId())
                .orElseThrow();
        assertThat(reloaded.getPayload()).isEqualTo(payload);
        assertThat(reloaded.getTools())
                .extracting(entry -> entry.path("callId").asString())
                .containsExactly("check", "publish");
        assertThat(objectMapper.readTree(basisRepository
                        .findTrace(workspace.getId(), job.getId())
                        .orElseThrow()))
                .isEqualTo(reloaded.getTools());
        var custody =
                basisRepository.findCustody(workspace.getId(), job.getId()).orElseThrow();
        assertThat(custody.getBasisDigest()).isEqualTo(kept.getBasisDigest());
        assertThat(custody.getCopyId()).isEqualTo(kept.getCopyId());
        assertThat(custody.getAdmissionDigest()).isEqualTo(kept.getAdmissionDigest());
        assertThat(objectMapper.readTree(custody.getCopies())).isEqualTo(copies);
    }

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
        var measured = oldTerminalJob(workspace);
        jobRepository.saveAllAndFlush(List.of(pending, unsettled, finished, refused, measured));
        runtimeJdbc.update(
                "UPDATE review_job SET measured_status='TIMED_OUT', measured_error='It timed out.' WHERE id=?",
                measured.getId());
        owners.ofWorkspaceJob(workspace.getId());
        var recordId = UUID.randomUUID();
        runtimeJdbc.update("""
                INSERT INTO composition_record (id, workspace_id, review_id, job_id,
                    public_review_digest, practice_page_prepared_at, conversation_prepared_at)
                VALUES (?, ?, ?, ?, repeat('a', 64), now(), now())
                """, recordId, workspace.getId(), finished.getReviewId(), finished.getId());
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
        assertThat(runtimeJdbc.queryForList(
                        "SELECT id FROM review_job WHERE id IN (?, ?)"
                                + " AND num_nonnulls(output, outcome, measured_status, measured_error) > 0",
                        UUID.class,
                        refused.getId(),
                        measured.getId()))
                .as("an outcome or a measurement's end goes with its job's payload, also without an output")
                .isEmpty();
        assertThat(runtimeJdbc.queryForList("SELECT id FROM composition_record WHERE id=?", UUID.class, recordId))
                .containsExactly(recordId);
        assertThat(jobRepository.deleteUnreferencedTerminalRowsOlderThan(cutoff, 500))
                .extracting(ReviewJobRepository.DeletedJob::getRunId)
                .contains(finished.getRunId())
                .doesNotContain(pending.getRunId(), unsettled.getRunId());
        assertThat(runtimeJdbc.queryForList("SELECT id FROM composition_record WHERE id=?", UUID.class, recordId))
                .isEmpty();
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

    private ReviewCompositionBasis basis(ReviewJob job, Instant expiresAt) {
        var basis = new ReviewCompositionBasis();
        basis.setJobId(job.getId());
        basis.setWorkspaceId(job.getWorkspaceId());
        basis.setAdmissionAttempt(0);
        basis.setAdmissionDigest("a".repeat(64));
        basis.setBasisVersion(1);
        basis.setBasisDigest("b".repeat(64));
        basis.setCopyId(UUID.randomUUID());
        basis.setExpiresAt(expiresAt);
        basis.setPayload(objectMapper.createObjectNode());
        return basis;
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

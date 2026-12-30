package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The recorded files of a copy stay exactly while a later attempt of its job may go on from it. */
@Tag("integration")
class KeptCopyRetentionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private EvidenceCaptures captures;

    @Autowired
    private AttemptInputs inputs;

    @Autowired
    private EvidenceFileReads reads;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private PracticeModelTestFixtures models;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @TempDir
    Path root;

    /** What became of the job or its copy since the capture, and whether the files stay. */
    private enum Since {
        RUNS(true),
        WAITS(true),
        SEALED_AND_COMPOSES(false),
        WAITS_WITH_INCOMPLETE_LINEAGE(false),
        FAILED(false),
        CANCELLED(false),
        COPY_EXPIRED(false),
        COPY_ERASED(false),
        CAPTURED_AGAIN(false);

        private final boolean stays;

        Since(boolean stays) {
            this.stays = stays;
        }
    }

    @ParameterizedTest
    @EnumSource(Since.class)
    void shouldKeepTheFilesOnlyWhileALaterAttemptMayUseThem(Since since) throws Exception {
        var job =
                runningJob("kept-copy-" + since.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        Path file = Files.writeString(root.resolve("item.json"), "{}");
        UUID copy = CapturedCopies.publish(captures, inputs, job, Map.of("context/item.json", file));
        become(since, job);

        inputs.removeEnded();
        if (since == Since.COPY_EXPIRED)
            assertThatThrownBy(() -> reads.prepareManifest(job, Set.of(), null))
                    .isInstanceOfSatisfying(
                            CheckoutUnverifiedException.class,
                            failure -> assertThat(failure.reason())
                                    .isEqualTo(CheckoutUnverifiedException.Reason.COPY_EXPIRED));

        assertThat(jdbc.queryForList(
                        "SELECT copy_id FROM review_attempt_input WHERE job_id=? AND copy_id=?",
                        UUID.class,
                        job.getId(),
                        copy))
                .isEqualTo(since.stays ? List.of(copy) : List.of());
    }

    private void become(Since since, ReviewJob job) {
        switch (since) {
            case RUNS -> {}
            case WAITS -> job(job, "status='QUEUED'");
            case SEALED_AND_COMPOSES ->
                job(job, "status='QUEUED',admission_attempt=attempt,admission_digest=repeat('d',64)");
            case WAITS_WITH_INCOMPLETE_LINEAGE -> {
                job(job, "status='QUEUED'");
                copy(job, "payload=payload || '{\"dependencies\":\"UNKNOWN\"}'");
            }
            case FAILED -> job(job, "status='FAILED',completed_at=now()");
            case CANCELLED -> job(job, "status='CANCELLED',completed_at=now()");
            case COPY_EXPIRED ->
                jdbc.update(
                        "UPDATE person_evidence_copy SET payload=jsonb_set(payload,'{copy,expiresAt}',to_jsonb(CAST(? AS text)))"
                                + " WHERE job_id=?",
                        Instant.now().minus(Duration.ofSeconds(1)).toString(),
                        job.getId());
            case COPY_ERASED -> copy(job, "state='ERASED'");
            // A new capture deletes the files of the copy before it, whatever pass runs next.
            case CAPTURED_AGAIN ->
                jdbc.update("UPDATE review_job SET evidence_copy_id=gen_random_uuid() WHERE id=?", job.getId());
        }
    }

    private void job(ReviewJob job, String change) {
        RuntimeJobTestData.updateJobs(jdbc, "UPDATE review_job SET " + change + " WHERE id=?", job.getId());
    }

    private void copy(ReviewJob job, String change) {
        jdbc.update("UPDATE person_evidence_copy SET " + change + " WHERE job_id=?", job.getId());
    }

    private ReviewJob runningJob(String name) {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(name));
        var work = models.work(
                workspace, name, "chat.thread", ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        var job = work.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        return RuntimeJobTestData.save(transactions, jdbc, jobs, job);
    }
}

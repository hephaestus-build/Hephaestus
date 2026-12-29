package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors.Request;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** What a failed attempt's error says comes from rows the server wrote itself, not from the sandbox's files. */
class AttemptServerErrorsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @Test
    void shouldKeepTheServersOwnErrorOnTheRunningAttemptOnly() {
        ReviewJob job = runningJob();
        var metrics = new SimpleMeterRegistry();
        var errors = new AttemptServerErrors(jobs, mapper, transactions, metrics);
        var identity = new AdmissionIdentity(
                job.getId(), job.getWorkspaceId(), job.getAttempt(), Objects.requireNonNull(job.getRunId()));

        errors.record(
                new AdmissionIdentity(
                        job.getId(),
                        job.getWorkspaceId(),
                        job.getAttempt() + 1,
                        Objects.requireNonNull(job.getRunId())),
                Request.ADMIT,
                new IllegalStateException("another attempt"));
        assertThat(capture(job)).as("another attempt writes nothing").doesNotContain("serverError");

        errors.record(identity, Request.SAVE, new DataAccessResourceFailureException("connection to db-host lost"));

        assertThat(metrics.get("agent.job.server.error").counter().count()).isEqualTo(2);
        ReviewJob stored = jobs.findById(job.getId()).orElseThrow();
        assertThat(AttemptServerErrors.describe(stored.getCapture(), stored.getAttempt()))
                .isEqualTo("The server answered the review's results with its own error when it saved a result: a"
                        + " database operation failed.");
        assertThat(capture(job)).as("never the exception's message").doesNotContain("db-host");
    }

    @Test
    void shouldKeepAReviewProgramsCrashOnTheRunningAttemptOnly() {
        ReviewJob job = runningJob();
        UUID run = Objects.requireNonNull(job.getRunId());
        var write = new TransactionTemplate(transactions);

        Integer other = write.execute(status -> jobs.recordDiagnosis(
                job.getId(),
                job.getWorkspaceId(),
                job.getAttempt() + 1,
                run,
                RunnerEnd.WORKFLOW_FAILURE_KEY,
                "{\"failure\":\"WORKFLOW_FAILED\"}"));
        assertThat(other).as("another attempt writes nothing").isZero();
        Integer own = write.execute(status -> jobs.recordDiagnosis(
                job.getId(),
                job.getWorkspaceId(),
                job.getAttempt(),
                run,
                RunnerEnd.WORKFLOW_FAILURE_KEY,
                "{\"spent\":0,\"failure\":\"WORKFLOW_FAILED\"}"));
        assertThat(own).isOne();

        assertThat(capture(job)).contains("WORKFLOW_FAILED");
    }

    private ReviewJob runningJob() {
        String name = "server-error-" + UUID.randomUUID().toString().substring(0, 8);
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(name));
        var work = modelFixtures.work(
                workspace, name, "chat.thread", Math.floorMod(UUID.randomUUID().getLeastSignificantBits(), 1_000_000L));
        var job = work.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        return RuntimeJobTestData.save(new TransactionTemplate(transactions), jdbc, jobs, job);
    }

    private String capture(ReviewJob job) {
        return Objects.requireNonNullElse(
                jdbc.queryForObject("SELECT capture::text FROM review_job WHERE id = ?", String.class, job.getId()),
                "");
    }
}

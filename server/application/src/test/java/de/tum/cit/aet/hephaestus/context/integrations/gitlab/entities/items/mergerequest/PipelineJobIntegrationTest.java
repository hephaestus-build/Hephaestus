package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTablesIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

/** The jobs and the test suites of the head pipeline, one row for each. */
class PipelineJobIntegrationTest extends GitLabTablesIntegrationTest {
    private static final String SHA = "a".repeat(40);
    private static final String PIPELINE = "/o/r/-/pipelines/31";
    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    private TransactionTemplate transactions;

    private long change;

    @BeforeEach
    void mergeRequest() {
        var request = mergeRequest(31, true);
        item(ScmItemEvents.MERGE_REQUEST, request);
        change = Objects.requireNonNull(request.getId());
    }

    @Test
    void shouldReadTheJobsAndTheReportBackInTheirOrderWhenTheListChangesPlaces() {
        var build = job(1, "build", "SUCCESS", AT);
        var test = job(2, "test", "FAILED", AT);
        var deploy = job(3, "deploy", "CREATED", null);
        var report = new HeadPipelineDetails.Report(
                new HeadPipelineDetails.Counts(5, 2, 1, 1, 1),
                true,
                List.of(
                        new HeadPipelineDetails.Suite("unit", new HeadPipelineDetails.Counts(3, 1, 0, 1, 1)),
                        new HeadPipelineDetails.Suite("e2e", new HeadPipelineDetails.Counts(2, 1, 1, 0, 0))));

        for (var read : List.of(
                new HeadPipelineDetails(SHA, PIPELINE, List.of(build, test), true, report),
                new HeadPipelineDetails(SHA, PIPELINE, List.of(deploy, test, build), false, report),
                new HeadPipelineDetails(SHA, PIPELINE, List.of(test), true, null))) {
            store(SHA, read);
            assertThat(stored()).isEqualTo(read);
        }
    }

    @Test
    void shouldDropTheJobsOfTheEarlierCommitWhenAnotherCommitIsObserved() {
        store(SHA, new HeadPipelineDetails(SHA, PIPELINE, List.of(job(1, "build", "SUCCESS", AT)), true, null));

        transactions.executeWithoutResult(status ->
                mergeRequests.findById(change).orElseThrow().observeHeadPipeline("b".repeat(40), "running", AT));

        assertThat(stored()).isNull();
        assertThat(rows()).isZero();
        refused(
                "has no stored pipeline",
                "INSERT INTO gitlab.pipeline_job(merge_request_id,position,native_id,name,status)"
                        + " VALUES (?,0,1,'build','SUCCESS')");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            uq_pipeline_job_native         | INSERT INTO gitlab.pipeline_job(merge_request_id,position,native_id,name,status) VALUES (?,1,1,'build','SUCCESS')
            ck_merge_request_head_pipeline | UPDATE gitlab.merge_request SET head_pipeline_complete = NULL WHERE id = ?
            ck_merge_request_head_pipeline | UPDATE gitlab.merge_request SET head_pipeline_status = NULL WHERE id = ?
            ck_merge_request_tests         | UPDATE gitlab.merge_request SET tests_total = 1 WHERE id = ?
            """)
    void shouldRefuseAPipelineThatNoReadCanHaveShown(String constraint, String statement) {
        store(SHA, new HeadPipelineDetails(SHA, PIPELINE, List.of(job(1, "build", "SUCCESS", AT)), true, null));

        refused(constraint, statement);
        assertThat(rows()).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"pipeline_job", "pipeline_test_suite"})
    void shouldNotMoveAPartToAMergeRequestWithoutAPipeline(String table) {
        var counts = new HeadPipelineDetails.Counts(1, 1, 0, 0, 0);
        store(
                SHA,
                new HeadPipelineDetails(
                        SHA,
                        PIPELINE,
                        List.of(job(1, "build", "SUCCESS", AT)),
                        true,
                        new HeadPipelineDetails.Report(
                                counts, false, List.of(new HeadPipelineDetails.Suite("unit", counts)))));
        long other = Objects.requireNonNull(mergeRequest(32, true).getId());

        refused(
                "has no stored pipeline",
                "UPDATE gitlab." + table + " SET merge_request_id = " + other + " WHERE merge_request_id = ?");
    }

    private static HeadPipelineDetails.Job job(long id, String name, String status, @Nullable Instant finishedAt) {
        return new HeadPipelineDetails.Job(
                id, name, "stage", status, null, finishedAt, HeadPipelineDetails.Job.path(PIPELINE, id));
    }

    private void store(String sha, HeadPipelineDetails read) {
        transactions.executeWithoutResult(status -> {
            var row = mergeRequests.findById(change).orElseThrow();
            row.observeHeadPipeline(sha, "failed", AT);
            row.setHeadPipeline(read);
        });
    }

    private @Nullable HeadPipelineDetails stored() {
        return mergeRequests
                .findHeadPipeline(workspaceId, change)
                .map(HeadPipeline::details)
                .orElse(null);
    }

    private int rows() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM gitlab.pipeline_job WHERE merge_request_id = ?", Integer.class, change));
    }

    private void refused(String constraint, String statement) {
        assertThatThrownBy(() -> jdbc.update(statement, change))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}

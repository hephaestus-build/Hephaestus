package de.tum.cit.aet.hephaestus.reviews.step;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.json.JsonMapper;

/** The routes and the rows of a step for a test in another package. */
public final class ReviewStepFixtures {
    private ReviewStepFixtures() {}

    /** A mock behind the routes, to check what reached it. */
    public static Object steps() {
        return mock(ReviewSteps.class);
    }

    /** A step of {@code run} for one practice that ended well, on the job's current copy of the work. Returns its path. */
    public static String succeeded(
            JdbcTemplate owner,
            UUID jobId,
            WorkflowInvocation run,
            ReviewStepKind kind,
            String name,
            PinnedWorkflow practice) {
        String path = ReviewStepPath.root(practice.workflow().key(), run.identity()) + "/" + name + "["
                + CanonicalDigest.sha256Hex(practice.practiceKey()).substring(0, 32) + "]";
        owner.update("""
                INSERT INTO review_step(id,workspace_id,job_id,path,kind,evidence_copy_id,job_attempt,
                  run_id,lease_epoch,workflow_digest,input_digest,lost_calls,status,started_at,ended_at,
                  content,content_bytes)
                SELECT gen_random_uuid(),workspace_id,id,?,?,evidence_copy_id,attempt,run_id,1,
                  ?,repeat('d',64),0,'SUCCEEDED',now(),now(),'{"output":1}',12
                FROM review_job WHERE id=?
                """, path, kind.name(), practice.workflow().digest(), jobId);
        return path;
    }

    /** The routes over the application's own steps. */
    public static ReviewStepController controller(ApplicationContext context) {
        return new ReviewStepController(context.getBean(ReviewSteps.class));
    }

    public static ReviewStepController controller(Object steps) {
        return new ReviewStepController((ReviewSteps) steps);
    }

    /**
     * The complete record of what {@code job} copied: {@code identities} and {@code repositories} are JSON arrays. Without
     * such a record nobody opens the contents of its steps.
     */
    public static void copied(long workspace, UUID job, String identities, String repositories) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (gen_random_uuid(),?,?,'READY',
                  jsonb_build_object('attempt',0,'identities',CAST(? AS jsonb),'repositories',CAST(? AS jsonb),
                    'dependencies','COMPLETE'))
                """, workspace, job, identities, repositories);
    }

    /**
     * One stored step of the job's current attempt. {@code content} is the JSON object of its loop key, output and error.
     * Null means that it was deleted, or for a running step that there is none yet. A failed step carries the reason
     * MODEL_FAILED.
     */
    public static UUID store(long workspace, UUID job, String path, ReviewStepStatus status, @Nullable String content) {
        var id = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                INSERT INTO review_step(id,workspace_id,job_id,path,kind,evidence_copy_id,job_attempt,run_id,
                    lease_epoch,workflow_digest,input_digest,lost_calls,status,reason,started_at,ended_at,content,
                    content_bytes)
                SELECT ?,?,j.id,?,'AGENT',gen_random_uuid(),j.attempt,j.run_id,1,repeat('a',64),repeat('b',64),0,?,CASE WHEN ?='FAILED' THEN 'MODEL_FAILED' END,
                    clock_timestamp(),CASE WHEN ?<>'RUNNING' THEN clock_timestamp() END,CAST(? AS jsonb),?
                FROM review_job j WHERE j.id=?
                """,
                        id,
                        workspace,
                        path,
                        status.name(),
                        status.name(),
                        status.name(),
                        content,
                        status == ReviewStepStatus.RUNNING ? 0 : 10,
                        job);
        return id;
    }

    /** The place of the outermost step of this run of the package. */
    public static String root(PinnedWorkflow.Workflow workflow, WorkflowInvocation run) {
        return ReviewStepPath.root(workflow.key(), run.identity());
    }

    /** One open agent step per invocation, on the job's current copy. */
    public static List<UUID> agents(ReviewJob job, List<WorkflowInvocation> runs) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        UUID copy = UUID.randomUUID();
        owner.update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (?,?,?,'READY',
                  jsonb_build_object('attempt',0,'identities','[]'::jsonb,'repositories','[]'::jsonb,'dependencies','COMPLETE',
                    'copy',jsonb_build_object('expiresAt',now()+interval '24 hours')))
                """, copy, job.getWorkspaceId(), job.getId());
        owner.update("UPDATE review_job SET evidence_copy_id=? WHERE id=?", copy, job.getId());
        owner.update(
                "UPDATE review SET checks=jsonb_set(checks,'{invocations}',CAST(? AS jsonb)) WHERE id=?",
                new JsonMapper().writeValueAsString(runs),
                job.getReviewId());
        return runs.stream().map(run -> agent(owner, job, copy, run)).toList();
    }

    private static UUID agent(JdbcTemplate owner, ReviewJob job, UUID copy, WorkflowInvocation run) {
        UUID step = UUID.randomUUID();
        owner.update(
                """
            INSERT INTO review_step(id,workspace_id,job_id,path,kind,evidence_copy_id,job_attempt,
              run_id,lease_epoch,workflow_digest,input_digest,lost_calls,status,started_at,content_bytes)
            VALUES (?,?,?,?,'AGENT',?,?,?,?,repeat('a',64),repeat('b',64),0,'RUNNING',now(),0)
            """,
                step,
                job.getWorkspaceId(),
                job.getId(),
                ReviewStepPath.root("steps", run.identity()) + "/check",
                copy,
                job.getAttempt(),
                job.getRunId(),
                ReviewRunKind.epoch(job.getAttempt()));
        return step;
    }

    public static void changeEpoch(ReviewJob job, int delta) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_step SET lease_epoch=lease_epoch+? WHERE workspace_id=? AND job_id=?",
                        delta,
                        job.getWorkspaceId(),
                        job.getId());
    }

    /** The same end write as a failed agent step, inside the caller's transaction. */
    public static int finishAgent(ApplicationContext context, ReviewJob job, UUID step) {
        context.getBean(OwnerScope.class).ofWorkspaceJob(job.getWorkspaceId());
        var claim = new ReviewStepRepository.Claim(job.getId(), job.getRunId(), ReviewRunKind.epoch(job.getAttempt()));
        var end = new ReviewSteps.Finish(ReviewStepStatus.FAILED, ReviewStepReason.TIMED_OUT, null);
        return context.getBean(ReviewStepRepository.class).finish(job.getWorkspaceId(), claim, step, end);
    }

    public static void closeAgent(ReviewJob job) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_step SET status='FAILED',reason='TIMED_OUT',ended_at=now() WHERE workspace_id=? AND job_id=?",
                        job.getWorkspaceId(),
                        job.getId());
    }

    /** Stores a step of the job that succeeded on this copy of the work, with its output. */
    public static void store(long workspaceId, UUID jobId, UUID copyId) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO review_step(id,workspace_id,job_id,path,kind,evidence_copy_id,job_attempt,
                  run_id,lease_epoch,workflow_digest,input_digest,lost_calls,status,started_at,ended_at,
                  content,content_bytes)
                SELECT ?,workspace_id,id,'read','READ',?,attempt,run_id,1,repeat('a',64),repeat('b',64),0,
                  'SUCCEEDED',now(),now(),CAST('{"output":"a quote"}' AS jsonb),20
                FROM review_job WHERE id=? AND workspace_id=?
                """, UUID.randomUUID(), copyId, jobId, workspaceId);
    }

    /** The jobs among these whose steps still have contents. */
    public static List<@Nullable UUID> withContents(UUID... jobIds) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT DISTINCT job_id FROM review_step WHERE content IS NOT NULL AND job_id=ANY(?)",
                        UUID.class,
                        new SqlArrayValue("uuid", (Object[]) jobIds));
    }
}

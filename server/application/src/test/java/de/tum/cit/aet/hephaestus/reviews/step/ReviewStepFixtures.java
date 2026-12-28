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

public final class ReviewStepFixtures {
    private ReviewStepFixtures() {}

    public static Object steps() {
        return mock(ReviewSteps.class);
    }

    public static String succeeded(
            JdbcTemplate owner,
            UUID jobId,
            WorkflowInvocation run,
            ReviewStepKind kind,
            String name,
            PinnedWorkflow practice) {
        UUID id = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO review_step(id,workspace_id,job_id,call_key,kind,evidence_copy_id,job_attempt,
                  run_id,lease_epoch,status,started_at,ended_at,content,content_bytes)
                SELECT ?,workspace_id,id,?,?,evidence_copy_id,attempt,run_id,1,'SUCCEEDED',now(),now(),'{"answer":1}',12
                FROM review_job WHERE id=?
                """, id, CanonicalDigest.sha256Hex(practice.practiceKey() + name + run.identity()), kind.name(), jobId);
        return id.toString();
    }

    public static ReviewStepController controller(ApplicationContext context) {
        return new ReviewStepController(context.getBean(ReviewSteps.class), new JsonMapper());
    }

    public static ReviewStepController controller(Object steps) {
        return new ReviewStepController((ReviewSteps) steps, new JsonMapper());
    }

    public static void copied(long workspace, UUID job, String identities, String repositories) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (gen_random_uuid(),?,?,'READY',
                  jsonb_build_object('attempt',0,'identities',CAST(? AS jsonb),'repositories',CAST(? AS jsonb),
                    'dependencies','COMPLETE'))
                """, workspace, job, identities, repositories);
    }

    public static UUID store(
            long workspace, UUID job, String key, ReviewStepView.State status, @Nullable String content) {
        var id = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                INSERT INTO review_step(id,workspace_id,job_id,call_key,kind,evidence_copy_id,job_attempt,run_id,
                    lease_epoch,status,reason,started_at,ended_at,content,content_bytes)
                SELECT ?,?,j.id,?,'WORKFLOW',coalesce(j.evidence_copy_id,gen_random_uuid()),j.attempt,j.run_id,1,
                    ?,CASE WHEN ?='FAILED' THEN 'MODEL_FAILED' END,clock_timestamp(),
                    CASE WHEN ?<>'RUNNING' THEN clock_timestamp() END,CAST(? AS jsonb),?
                FROM review_job j WHERE j.id=? AND j.workspace_id=?
                """,
                        id,
                        workspace,
                        CanonicalDigest.sha256Hex(key),
                        status.name(),
                        status.name(),
                        status.name(),
                        content,
                        content == null ? (status == ReviewStepView.State.RUNNING ? 0 : 2) : content.length(),
                        job,
                        workspace);
        return id;
    }

    public static List<UUID> agents(ReviewJob job, List<WorkflowInvocation> runs) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        UUID copy = UUID.randomUUID();
        owner.update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (?,?,?,'READY',
                  jsonb_build_object('attempt',0,'identities','[]'::jsonb,'repositories','[]'::jsonb,'dependencies','COMPLETE',
                    'copy',jsonb_build_object('expiresAt',now()+interval '24 hours')))
                """, copy, job.getWorkspaceId(), job.getId());
        owner.update("UPDATE review_job SET evidence_copy_id=? WHERE id=?", copy, job.getId());
        return runs.stream()
                .map(run -> agent(owner, job, copy, run.practiceIds().getFirst()))
                .toList();
    }

    private static UUID agent(JdbcTemplate owner, ReviewJob job, UUID copy, long practice) {
        UUID step = UUID.randomUUID();
        owner.update(
                """
            INSERT INTO review_step(id,workspace_id,job_id,call_key,kind,practice_id,model,evidence_copy_id,job_attempt,
              run_id,lease_epoch,status,started_at,content,content_bytes)
            VALUES (?,?,?,?,'AGENT',?,'STRONG',?,?,?,?,'RUNNING',now(),'{}',2)
            """,
                step,
                job.getWorkspaceId(),
                job.getId(),
                CanonicalDigest.sha256Hex(step.toString()),
                practice,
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

    public static int finishAgent(ApplicationContext context, ReviewJob job, UUID step) {
        context.getBean(OwnerScope.class).ofWorkspaceJob(job.getWorkspaceId());
        return context.getBean(ReviewStepRepository.class).end(job.getWorkspaceId(), step, "FAILED", "TIME", "{}");
    }

    public static void closeAgent(ReviewJob job) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                UPDATE review_step SET status='FAILED',reason='TIME',ended_at=now() WHERE workspace_id=? AND job_id=?
                """, job.getWorkspaceId(), job.getId());
    }

    public static void store(long workspaceId, UUID jobId, UUID copyId) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO review_step(id,workspace_id,job_id,call_key,kind,evidence_copy_id,job_attempt,
                  run_id,lease_epoch,status,started_at,ended_at,content,content_bytes)
                SELECT ?,workspace_id,id,repeat('a',64),'WORKFLOW',?,attempt,run_id,1,
                  'SUCCEEDED',now(),now(),CAST('{"answer":"a quote"}' AS jsonb),20
                FROM review_job WHERE id=? AND workspace_id=?
                """, UUID.randomUUID(), copyId, jobId, workspaceId);
    }

    public static List<@Nullable UUID> withContents(UUID... jobIds) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT DISTINCT job_id FROM review_step WHERE content IS NOT NULL AND job_id=ANY(?)",
                        UUID.class,
                        new SqlArrayValue("uuid", (Object[]) jobIds));
    }
}

package de.tum.cit.aet.hephaestus.reviews.step;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSandboxBinding;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class ReviewStepFixtures {
    private ReviewStepFixtures() {}

    public static Object steps() {
        return mock(ReviewSteps.class);
    }

    public static ReviewStepController controller(ApplicationContext context) {
        var json = new JsonMapper();
        return new ReviewStepController(context.getBean(ReviewSteps.class), json, mock(ReviewSandboxBinding.class));
    }

    public static ReviewStepController controller(Object steps) {
        var json = new JsonMapper();
        return new ReviewStepController((ReviewSteps) steps, json, mock(ReviewSandboxBinding.class));
    }

    public static void copied(long workspace, UUID job, String identities, String repositories) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (gen_random_uuid(),?,?,'READY',
                  jsonb_build_object('attempt',0,'identities',CAST(? AS jsonb),'repositories',CAST(? AS jsonb),
                    'dependencies','COMPLETE'))
                """, workspace, job, identities, repositories);
    }

    /** Record a workflow through the journal that handles calls of a running job. */
    public static UUID workflow(ApplicationContext context, UUID jobId, String practice) {
        var job = context.getBean(ReviewJobRepository.class).findById(jobId).orElseThrow();
        var jdbc = PostgreSQLTestContainer.ownerJdbc();
        UUID copy = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (?,?,?,'READY',
              jsonb_build_object('attempt',?,'identities','[]'::jsonb,'repositories','[]'::jsonb,
                'dependencies','COMPLETE','copy',jsonb_build_object('expiresAt',now()+interval '24 hours')))
            """, copy, job.getWorkspaceId(), jobId, job.getAttempt());
        jdbc.update(
                "UPDATE review_job SET evidence_copy_id=? WHERE workspace_id=? AND id=?",
                copy,
                job.getWorkspaceId(),
                jobId);
        var journal = context.getBean(ReviewSteps.class);
        var fence = RuntimeJobTestData.fence(jdbc, job);
        var json = new JsonMapper();
        var id = beginWorkflow(context, job, practice);
        journal.start(fence, id);
        var content = json.createObjectNode();
        content.putArray("answer")
                .addObject()
                .put("practice", practice)
                .put("outcome", "MET")
                .put("reason", "The guard is present.");
        journal.end(fence, id, new ReviewSteps.Finish(null, content));
        return id;
    }

    public static UUID beginWorkflow(ApplicationContext context, ReviewJob job, String practice) {
        var journal = context.getBean(ReviewSteps.class);
        var fence = RuntimeJobTestData.fence(PostgreSQLTestContainer.ownerJdbc(), job);
        var json = new JsonMapper();
        var asked = json.createObjectNode().put("workflow", "review");
        asked.putArray("practices").add(practice);
        asked.putArray("people");
        return journal.begin(
                        fence,
                        new ReviewSteps.Begin(
                                CanonicalDigest.sha256Hex("root"),
                                null,
                                ReviewStepKind.WORKFLOW,
                                null,
                                null,
                                null,
                                null,
                                asked))
                .id();
    }

    public static void fillJournal(ReviewJob job) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
            INSERT INTO review_step(id,workspace_id,job_id,call_key,kind,evidence_copy_id,job_attempt,run_id,
                lease_epoch,status,reason,asked_at,started_at,ended_at,content,content_bytes)
            SELECT gen_random_uuid(),workspace_id,id,lpad(n::text,64,'0'),'WORKFLOW',evidence_copy_id,attempt,run_id,?,
                'FAILED','WORKFLOW_FAILED',now(),now(),now(),'{}',2
            FROM review_job CROSS JOIN generate_series(1,?) n WHERE workspace_id=? AND id=?
            """,
                        ReviewRunKind.epoch(job.getAttempt()),
                        ReviewCallLimits.STANDARD.calls(),
                        job.getWorkspaceId(),
                        job.getId());
    }

    public static UUID store(
            long workspace, UUID job, String key, ReviewStepView.State status, @Nullable String content) {
        var id = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                INSERT INTO review_step(id,workspace_id,job_id,call_key,kind,evidence_copy_id,job_attempt,run_id,
                    lease_epoch,status,reason,asked_at,started_at,ended_at,content,content_bytes)
                SELECT ?,?,j.id,?,'WORKFLOW',coalesce(j.evidence_copy_id,gen_random_uuid()),j.attempt,j.run_id,1,
                    ?,CASE WHEN ? IN ('FAILED','STOPPED') THEN 'MODEL_FAILED' END,clock_timestamp(),clock_timestamp(),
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

    public static UUID answeredFeedback(
            ApplicationContext context, UUID jobId, UUID reader, JsonNode data, JsonNode answer) {
        var job = context.getBean(ReviewJobRepository.class).findById(jobId).orElseThrow();
        var fence = RuntimeJobTestData.fence(PostgreSQLTestContainer.ownerJdbc(), job);
        var journal = context.getBean(ReviewSteps.class);
        var json = new JsonMapper();
        var asked = json.createObjectNode().set("data", data);
        var call = journal.begin(
                        fence,
                        new ReviewSteps.Begin(
                                CanonicalDigest.sha256Hex(reader.toString()),
                                null,
                                ReviewStepKind.AGENT,
                                null,
                                null,
                                ReviewStepView.Model.STRONG,
                                null,
                                asked),
                        reader)
                .id();
        journal.start(fence, call);
        journal.end(
                fence,
                call,
                new ReviewSteps.Finish(null, json.createObjectNode().set("answer", answer)));
        return call;
    }

    public static List<UUID> agents(ReviewJob job, List<Long> practices) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        UUID copy = UUID.randomUUID();
        owner.update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (?,?,?,'READY',
                  jsonb_build_object('attempt',0,'identities','[]'::jsonb,'repositories','[]'::jsonb,'dependencies','COMPLETE',
                    'copy',jsonb_build_object('expiresAt',now()+interval '24 hours')))
                """, copy, job.getWorkspaceId(), job.getId());
        owner.update("UPDATE review_job SET evidence_copy_id=? WHERE id=?", copy, job.getId());
        return practices.stream().map(practice -> agent(owner, job, copy)).toList();
    }

    private static UUID agent(JdbcTemplate owner, ReviewJob job, UUID copy) {
        UUID step = UUID.randomUUID();
        owner.update(
                """
            INSERT INTO review_step(id,workspace_id,job_id,call_key,kind,model,evidence_copy_id,job_attempt,
              run_id,lease_epoch,status,asked_at,started_at,content,content_bytes)
            VALUES (?,?,?,?,'AGENT','STRONG',?,?,?,?,'RUNNING',now(),now(),'{}',2)
            """,
                step,
                job.getWorkspaceId(),
                job.getId(),
                CanonicalDigest.sha256Hex(step.toString()),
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
                  run_id,lease_epoch,status,asked_at,started_at,ended_at,content,content_bytes)
                SELECT ?,workspace_id,id,repeat('a',64),'WORKFLOW',?,attempt,run_id,1,
                  'SUCCEEDED',now(),now(),now(),CAST('{"answer":"a quote"}' AS jsonb),20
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

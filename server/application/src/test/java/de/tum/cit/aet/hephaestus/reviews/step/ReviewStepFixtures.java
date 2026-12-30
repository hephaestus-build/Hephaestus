package de.tum.cit.aet.hephaestus.reviews.step;


import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

public final class ReviewStepFixtures {
    private ReviewStepFixtures() {}

    public static void copied(long workspace, UUID job, String identities, String repositories) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES (gen_random_uuid(),?,?,'READY',
                  jsonb_build_object('attempt',0,'identities',CAST(? AS jsonb),'repositories',CAST(? AS jsonb),
                    'dependencies','COMPLETE'))
                """, workspace, job, identities, repositories);
    }

    /** Stores an ended workflow of the job's current copy, with the practice that it checked. */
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
        var content = new JsonMapper().createObjectNode();
        var asked = content.putObject("asked").put("workflow", "review");
        asked.putArray("practices").add(practice);
        asked.putArray("people");
        content.putArray("answer")
                .addObject()
                .put("practice", practice)
                .put("outcome", "MET")
                .put("reason", "The guard is present.");
        return store(job.getWorkspaceId(), jobId, "root", ReviewStepView.State.SUCCEEDED, content.toString());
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

    /** The key under which a sandbox stored the calls for one reader's feedback at one place. */
    public static UUID readerKey(UUID reviewId, long person, String place) {
        return UUID.nameUUIDFromBytes((reviewId + "/" + person + "/" + place).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Stores an ended call that wrote feedback for the reader in {@code plan}: its {@code person}, {@code place},
     * {@code results} and {@code history}. Only a call for the practice page belongs to its reader.
     */
    public static UUID answeredFeedback(long workspace, UUID reviewId, UUID jobId, ObjectNode plan, JsonNode answer) {
        long person = plan.path("person").asLong();
        String place = plan.path("place").asString();
        UUID key = readerKey(reviewId, person, place);
        var content = new JsonMapper().createObjectNode();
        content.putObject("asked").putObject("data");
        content.put("feedbackReaderId", key.toString());
        content.set("feedbackReader", plan);
        content.set("answer", answer);
        UUID call = store(workspace, jobId, key.toString(), ReviewStepView.State.SUCCEEDED, content.toString());
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_step SET kind='AGENT', model='STRONG', reader_key=?, reader_id=?"
                                + " WHERE workspace_id=? AND id=?",
                        key,
                        place.equals("PAGE") ? person : null,
                        workspace,
                        call);
        return call;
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

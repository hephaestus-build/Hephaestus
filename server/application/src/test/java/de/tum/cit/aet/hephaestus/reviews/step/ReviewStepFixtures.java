package de.tum.cit.aet.hephaestus.reviews.step;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;

/** The routes of a step for a test of the gateway in another package. */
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
                INSERT INTO review_step(id,workspace_id,job_id,path,try_number,name,kind,evidence_copy_id,job_attempt,
                  run_id,lease_epoch,workflow_digest,input_digest,output_digest,depends_on,status,started_at,ended_at,
                  content,content_bytes)
                SELECT gen_random_uuid(),workspace_id,id,?,1,?,?,evidence_copy_id,attempt,run_id,1,
                  ?,repeat('d',64),repeat('e',64),'{}','SUCCEEDED',now(),now(),'{"output":1}',12
                FROM review_job WHERE id=?
                """, path, name, kind.name(), practice.workflow().digest(), jobId);
        return path;
    }

    /** The routes over the application's own steps. */
    public static ReviewStepController controller(ApplicationContext context) {
        return new ReviewStepController(context.getBean(ReviewSteps.class));
    }

    public static ReviewStepController controller(Object steps) {
        return new ReviewStepController((ReviewSteps) steps);
    }

    /** Stores a step of the job that succeeded on this copy of the work, with its output. */
    public static void store(long workspaceId, UUID jobId, UUID copyId) {
        PostgreSQLTestContainer.ownerJdbc().update("""
                INSERT INTO review_step(id,workspace_id,job_id,path,try_number,name,kind,evidence_copy_id,job_attempt,
                  run_id,lease_epoch,workflow_digest,input_digest,output_digest,depends_on,status,started_at,ended_at,
                  content,content_bytes)
                SELECT ?,workspace_id,id,'read',1,'read','READ',?,attempt,run_id,1,repeat('a',64),repeat('b',64),
                  repeat('c',64),CAST('{}' AS text[]),'SUCCEEDED',now(),now(),CAST('{"output":"a quote"}' AS jsonb),20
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

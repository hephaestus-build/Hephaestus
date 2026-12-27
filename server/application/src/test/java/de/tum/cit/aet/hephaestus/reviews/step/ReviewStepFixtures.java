package de.tum.cit.aet.hephaestus.reviews.step;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.support.SqlArrayValue;

/** The routes of a step for a test of the gateway in another package. */
public final class ReviewStepFixtures {
    private ReviewStepFixtures() {}

    /** A mock behind the routes, to check what reached it. */
    public static Object steps() {
        return mock(ReviewSteps.class);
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

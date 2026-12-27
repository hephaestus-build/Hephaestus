package de.tum.cit.aet.hephaestus.reviews.step;

import static org.mockito.Mockito.mock;

import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/** The routes of a step for a test of the gateway in another package. */
public final class ReviewStepFixtures {
    private ReviewStepFixtures() {}

    /** A mock behind the routes, to check what reached it. */
    public static Object steps() {
        return mock(ReviewSteps.class);
    }

    /** A step of the job that ended well, on the job's current copy of the work. */
    public static void succeeded(JdbcTemplate owner, UUID jobId, String path) {
        owner.update("""
                INSERT INTO review_step(id,workspace_id,job_id,path,try_number,name,kind,evidence_copy_id,job_attempt,
                  run_id,lease_epoch,workflow_digest,input_digest,output_digest,depends_on,status,started_at,ended_at,
                  content,content_bytes)
                SELECT gen_random_uuid(),workspace_id,id,?,1,'check-practice','AGENT',evidence_copy_id,attempt,run_id,1,
                  repeat('c',64),repeat('d',64),repeat('e',64),'{}','SUCCEEDED',now(),now(),'{"output":1}',12
                FROM review_job WHERE id=?
                """, path, jobId);
    }

    /** The routes over the application's own steps. */
    public static ReviewStepController controller(ApplicationContext context) {
        return new ReviewStepController(context.getBean(ReviewSteps.class));
    }

    public static ReviewStepController controller(Object steps) {
        return new ReviewStepController((ReviewSteps) steps);
    }
}

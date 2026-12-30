package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Only deletes: nothing writes or reads these rows any more. */
public interface ReviewAttemptInputRepository extends Repository<ReviewAttemptInput, UUID> {

    /**
     * Deletes the rows that no attempt can use: those of an ended job, of a copy that is not its job's current one, that
     * expired or that was erased, and those that wait although no later attempt may take them over.
     */
    @WorkspaceAgnostic("Cross-workspace reconcile; each row is compared with its own job in its own workspace")
    @Modifying
    @Query(value = """
        DELETE FROM review_attempt_input i WHERE NOT EXISTS(
          SELECT 1 FROM review_job j
          JOIN person_evidence_copy c ON c.id=j.evidence_copy_id AND c.workspace_id=j.workspace_id
          WHERE j.id=i.job_id AND j.workspace_id=i.workspace_id AND c.id=i.copy_id AND c.state='READY'
            AND CAST(c.payload->'copy'->>'expiresAt' AS timestamptz)>now()
            AND (j.status='RUNNING' OR (j.status='QUEUED' AND j.admission_digest IS NULL
              AND c.payload->>'dependencies'='COMPLETE')))
        """, nativeQuery = true)
    int deleteEnded();
}

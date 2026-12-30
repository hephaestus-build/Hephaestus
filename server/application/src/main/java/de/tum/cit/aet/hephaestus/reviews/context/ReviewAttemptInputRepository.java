package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Access by job only: no listing, so no queue or admin read can carry a file. A read answers for the current copy. */
public interface ReviewAttemptInputRepository extends Repository<ReviewAttemptInput, UUID> {

    /** One recorded file, without its content. */
    interface File {
        String getPath();

        String getSha256();

        String getPermissions();

        int getBytes();

        /** The digest of the copy's complete list, which its receipt holds. */
        @Nullable
        String getListDigest();
    }

    @Modifying
    @Query(
            value =
                    "INSERT INTO review_attempt_input(id,workspace_id,job_id,copy_id,path,sha256,permissions,content)"
                            + " VALUES(gen_random_uuid(),:workspaceId,:jobId,:copyId,:#{#input.path()},:#{#input.sha256()},:#{#input.permissions()},:content)",
            nativeQuery = true)
    int record(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("copyId") UUID copyId,
            @Param("input") AttemptInputs.RecordedFile input,
            @Param("content") byte[] content);

    /** The files of the job's current copy, with the digest that its receipt names, in one statement. */
    @Query(value = """
        SELECT i.path AS "path", i.sha256 AS "sha256", i.permissions AS "permissions",
          octet_length(i.content) AS "bytes", c.payload->'copy'->>'digest' AS "listDigest"
        FROM review_attempt_input i
        JOIN review_job j ON j.id=i.job_id AND j.workspace_id=i.workspace_id AND j.evidence_copy_id=i.copy_id
        JOIN person_evidence_copy c ON c.id=i.copy_id AND c.workspace_id=i.workspace_id AND c.state='READY'
        WHERE i.workspace_id=:workspaceId AND i.job_id=:jobId ORDER BY i.path
        """, nativeQuery = true)
    List<File> findFiles(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId);

    @Query(value = """
        SELECT i.content FROM review_attempt_input i
        JOIN review_job j ON j.id=i.job_id AND j.workspace_id=i.workspace_id AND j.evidence_copy_id=i.copy_id
        WHERE i.workspace_id=:workspaceId AND i.job_id=:jobId AND i.path=:path
          AND octet_length(i.content) <= :maxBytes
        """, nativeQuery = true)
    byte @Nullable [] findContent(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("path") String path,
            @Param("maxBytes") long maxBytes);

    @Modifying
    @Query(value = """
        DELETE FROM review_attempt_input
        WHERE workspace_id=:workspaceId AND job_id=:jobId AND copy_id=:copyId AND path IN (:paths)
        """, nativeQuery = true)
    int deleteFiles(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("copyId") UUID copyId,
            @Param("paths") Collection<String> paths);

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

package de.tum.cit.aet.hephaestus.reviews.context;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.support.SqlArrayValue;

/** The rows of a copy that an earlier release stored for a job. */
public final class CapturedCopies {
    private CapturedCopies() {}

    /** Stores the rows of a copy with one file, for a job that never captured. */
    public static UUID store(JdbcTemplate jdbc, long workspaceId, UUID jobId) {
        var copy = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)"
                        + " VALUES(?,?,?,'READY','{\"identities\":[]}'::jsonb)",
                copy,
                workspaceId,
                jobId);
        storeFile(jdbc, workspaceId, jobId, copy);
        return copy;
    }

    /** Stores one file of a copy whose receipt exists. */
    public static void storeFile(JdbcTemplate jdbc, long workspaceId, UUID jobId, UUID copy) {
        jdbc.update(
                "INSERT INTO review_attempt_input(id,workspace_id,job_id,copy_id,path,sha256,permissions,content)"
                        + " VALUES(?,?,?,?,'context/stored.json',repeat('a',64),'r--------','work'::bytea)",
                UUID.randomUUID(),
                workspaceId,
                jobId,
                copy);
    }

    /** The copies that still have a stored file, of the given jobs. */
    public static List<@Nullable UUID> withFiles(JdbcTemplate jdbc, UUID... jobIds) {
        return jdbc.queryForList(
                "SELECT DISTINCT copy_id FROM review_attempt_input WHERE job_id=ANY(?)",
                UUID.class,
                new SqlArrayValue("uuid", (Object[]) jobIds));
    }
}

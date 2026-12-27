package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;

/** Captured copies of a job's work for tests that need no reviewed work. */
public final class CapturedCopies {
    private CapturedCopies() {}

    /** A copy of a capture that recorded no file. */
    public static Function<UUID, CopyContents> noFiles() {
        return copy -> contents(AttemptInputs.digest(List.of()), Instant.now().plus(Duration.ofHours(1)));
    }

    /** Publishes {@code files} as the current copy of the job, as its running attempt does. */
    public static UUID publish(EvidenceCaptures captures, AttemptInputs inputs, ReviewJob job, Map<String, Path> files)
            throws Exception {
        return publish(captures, inputs, job, files, null, Instant.now().plus(Duration.ofHours(1)));
    }

    public static UUID publish(
            EvidenceCaptures captures,
            AttemptInputs inputs,
            ReviewJob job,
            Map<String, Path> files,
            @Nullable CapturedInputs captured,
            Instant expiresAt)
            throws Exception {
        UUID copy = captures.beginCapture(job);
        captures.finishCapture(
                        job,
                        id -> contents(
                                inputs.record(job.getWorkspaceId(), job.getId(), id, files, captured), expiresAt))
                .close();
        return copy;
    }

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

    private static CopyContents contents(String digest, Instant expiresAt) {
        return new CopyContents(digest, Set.of(), expiresAt, List.of(), Map.of(), Map.of());
    }
}

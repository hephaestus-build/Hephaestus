package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;

/**
 * One file of a job's copy of the work, except the checkouts: those a server builds again from the recorded commit and
 * tree. The copy is named by its receipt ({@link PersonEvidenceCopy}), and a job has at most one current copy. Any server
 * builds the folder of the job's attempt from these rows ({@link JobEvidenceFiles#ensureAttemptFolder}), and a later
 * attempt goes on with the same copy ({@link JobEvidenceFiles#reuse}).
 *
 * <p>The rows live no longer than their copy is of use: the seal of a review deletes them, the reconcile deletes those
 * of an ended job and of an expired copy, and erasure deletes those of an erased copy. They are scoped to the job's
 * workspace and removed with the job. Written and read with SQL only.
 */
@Entity
@RawObservationAccess
@Table(
        name = "review_attempt_input",
        indexes = @Index(name = "idx_review_attempt_input_copy", columnList = "copy_id,workspace_id"),
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_review_attempt_input_path",
                        columnNames = {"workspace_id", "job_id", "copy_id", "path"}))
@Getter
@Setter
public class ReviewAttemptInput {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    @Column(name = "copy_id", nullable = false)
    private UUID copyId;

    /** The file's path in the attempt's folder. */
    @Column(nullable = false, length = 1024)
    private String path;

    /** The SHA-256 of {@link #content}, checked before a server writes the file. */
    @Column(nullable = false, length = 64)
    private String sha256;

    /** The frozen POSIX permissions; an executable practice program must stay executable on every server. */
    @Column(nullable = false, length = 9)
    private String permissions;

    @RawObservationAccess
    @Column(nullable = false)
    private byte[] content;

    @ColumnDefault("now()")
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;
}

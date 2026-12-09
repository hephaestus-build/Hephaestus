package de.tum.cit.aet.hephaestus.practices.feedback;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        name = "feedback_flag",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_feedback_flag_workspace_id",
                        columnNames = {"id", "workspace_id"}),
        indexes = {
            @Index(name = "idx_feedback_flag_feedback", columnList = "feedback_id,workspace_id"),
            @Index(name = "idx_feedback_flag_workspace_id", columnList = "workspace_id")
        })
@NoArgsConstructor
public class FeedbackFlag {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "feedback_id", nullable = false)
    private UUID feedbackId;

    @Column(columnDefinition = "TEXT")
    private @Nullable String note;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "withdrawn_at")
    private @Nullable Instant withdrawnAt;

    // Retains the number of readers shown even when an erased reader no longer has a row.
    @Column(name = "reader_count", nullable = false)
    private int readerCount;
}

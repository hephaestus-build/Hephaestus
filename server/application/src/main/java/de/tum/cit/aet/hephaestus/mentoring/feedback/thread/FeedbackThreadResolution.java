package de.tum.cit.aet.hephaestus.mentoring.feedback.thread;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Why the Mentor wants to change a thread, and the decision that stops a change. */
@Entity
@Table(
        name = "feedback_thread_resolution",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_feedback_thread_resolution_thread",
                    columnNames = {"workspace_id", "item_id", "thread_ref"})
        })
@Getter
@NoArgsConstructor
public class FeedbackThreadResolution {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "item_id", nullable = false)
    private long itemId;

    /** The provider thread: a GitHub review thread node or a GitLab discussion. */
    @Column(name = "thread_ref", nullable = false, columnDefinition = "TEXT")
    private String threadRef;

    /** The copy whose note starts the thread, in the newest revision that owns it; its cited problems decide. */
    @Column(name = "copy_id", nullable = false)
    private UUID copyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "stop_reason", length = 32)
    private @Nullable FeedbackThreadStopReason stopReason;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    void follow(UUID copy, Instant at) {
        copyId = copy;
        stopReason = null;
        changedAt = at;
    }

    void record(@Nullable FeedbackThreadStopReason reason, Instant at) {
        stopReason = reason;
        changedAt = at;
    }
}

package de.tum.cit.aet.hephaestus.reviews.review.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** The event owns the version and evidence. An observation without an event only checks current results. */
@Entity
@Table(name = "review_occasion")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReviewOccasion {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Column(name = "event_id")
    private @Nullable UUID eventId;

    @Column(length = 128)
    private @Nullable String name;

    @Column(name = "item_version", columnDefinition = "text")
    private @Nullable String itemVersion;

    @Column(name = "occurred_at")
    private @Nullable Instant occurredAt;

    @Column(name = "wake_retry_at")
    private @Nullable Instant wakeRetryAt;

    @Column(nullable = false, length = 16)
    private String state;

    @Column(length = 48)
    private @Nullable String reason;

    @Column(name = "decided_at", nullable = false)
    private Instant decidedAt;

    @Column(name = "last_attempted_at")
    private @Nullable Instant lastAttemptedAt;

    @Column(name = "retry_at")
    private @Nullable Instant retryAt;

    @Column(name = "wake_id")
    private @Nullable UUID wakeId;

    @Column(name = "wake_at")
    private @Nullable Instant wakeAt;

    @Column(name = "wake_offered_at")
    private @Nullable Instant wakeOfferedAt;

    @Column(name = "wake_attempted_at")
    private @Nullable Instant wakeAttemptedAt;

    @ColumnDefault("false")
    @Column(name = "source_unavailable", nullable = false)
    private boolean sourceUnavailable;
}

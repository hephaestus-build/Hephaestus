package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyOutcome;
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
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/**
 * One copy outside Hephaestus that a store removed before its erasure step (#5447 C, B40): today the mentor's own Slack
 * posts, which the mentor's retract deletes. The erasure keeps it on the request, as it keeps its reply deletes, so a
 * disconnect or a workspace purge that deletes the store's rows during the wait changes nothing it decides. It goes with
 * the request's completion. {@link PersonDataExternalRemovals} writes it.
 */
@Entity
@Table(
        name = "person_data_external_removal",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_person_data_external_removal_request_removal",
                        columnNames = {"request_id", "removal_id"}))
@Getter
@Setter
public class PersonDataExternalRemoval {
    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    /** The store whose step removed the copy. */
    @Column(nullable = false, length = 64)
    private String store;

    /** The store's stable id for the copy: the mentor's original effect. */
    @Column(name = "removal_id", nullable = false)
    private UUID removalId;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** The copy's provider locator, ids only; it follows the copy while the removal is open. */
    @Column(nullable = false, length = 512)
    private String locator;

    /** The outbox action that removes the copy, while one may run. */
    @Column(name = "action_id")
    private @Nullable UUID actionId;

    /** When the removal was enqueued; the wait bound counts from it. */
    @Column(name = "enqueued_at", nullable = false)
    private Instant enqueuedAt = Instant.now();

    /** What the removal came to; empty while it may still run. The values of the reply deletes. */
    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable ErasureReplyOutcome outcome;

    /** Why the erasure ended a removal itself: {@code WAIT_BOUND} or {@code ROW_GONE}. */
    @Column(name = "last_code", length = 48)
    private @Nullable String lastCode;

    /** When an administrator resolved a copy that Hephaestus could not remove. */
    @Column(name = "resolved_at")
    private @Nullable Instant resolvedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected PersonDataExternalRemoval() {
        this.requestId = new UUID(0, 0);
        this.store = "";
        this.removalId = new UUID(0, 0);
        this.locator = "";
    }
}

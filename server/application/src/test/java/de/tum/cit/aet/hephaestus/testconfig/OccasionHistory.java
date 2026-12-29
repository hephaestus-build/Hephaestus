package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.reviews.review.ItemEventState;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEvent;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/** Snapshot of the fact and the committed decision, including the interval before the listener opens it. */
@Getter
@RequiredArgsConstructor
public final class OccasionHistory {
    private final ItemEvent fact;
    private final ItemEventState state;
    private final @Nullable ReviewRequestReason reason;
    private final @Nullable Instant decidedAt;
    private final @Nullable Instant retryAt;
    private final @Nullable Instant lastAttemptedAt;

    public static OccasionHistory of(ItemEvent event) {
        return PostgreSQLTestContainer.ownerJdbc()
                .query(
                        """
            SELECT state,reason,decided_at,retry_at,last_attempted_at FROM review_occasion
            WHERE workspace_id=? AND item_id=? AND id=?
            """,
                        (rs, index) -> {
                            var reason = rs.getString("reason");
                            var retry = rs.getObject("retry_at", OffsetDateTime.class);
                            var attempt = rs.getObject("last_attempted_at", OffsetDateTime.class);
                            return new OccasionHistory(
                                    event,
                                    ItemEventState.valueOf(Objects.requireNonNull(rs.getString("state"))),
                                    reason == null ? null : ReviewRequestReason.valueOf(reason),
                                    Objects.requireNonNull(rs.getObject("decided_at", OffsetDateTime.class))
                                            .toInstant(),
                                    retry == null ? null : retry.toInstant(),
                                    attempt == null ? null : attempt.toInstant());
                        },
                        event.getWorkspaceId(),
                        event.getItemId(),
                        event.getId())
                .stream()
                .findFirst()
                .orElseGet(() -> new OccasionHistory(event, ItemEventState.RECORDED, null, null, null, null));
    }

    public UUID getId() {
        return fact.getId();
    }

    public String getName() {
        return fact.getName();
    }

    public long getWorkspaceId() {
        return fact.getWorkspaceId();
    }

    public long getItemId() {
        return fact.getItemId();
    }

    public Instant getOccurredAt() {
        return fact.getOccurredAt();
    }

    public FoundBy getFoundBy() {
        return fact.getFoundBy();
    }

    public @Nullable Instant getEvidenceExpiresAt() {
        return fact.getEvidenceExpiresAt();
    }

    public @Nullable JsonNode getEvidence() {
        return fact.getEvidence();
    }

    public @Nullable String getPendingFence() {
        return fact.getPendingFence();
    }

    public @Nullable String getItemVersion() {
        return fact.getItemVersion();
    }

    /** Adds the decision to an event created directly by a fixture. */
    public static void decide(UUID eventId, String state, @Nullable String reason, @Nullable Instant retryAt) {
        decide(PostgreSQLTestContainer.ownerJdbc(), eventId, state, reason, retryAt);
    }

    /** For a context with its own database. */
    public static void decide(
            JdbcTemplate owner, UUID eventId, String state, @Nullable String reason, @Nullable Instant retryAt) {
        int count = owner.update("""
            INSERT INTO review_occasion(id,event_id,workspace_id,item_id,name,item_version,occurred_at,state,reason,decided_at,retry_at)
            SELECT id,id,workspace_id,item_id,name,item_version,occurred_at,?,?,occurred_at,? FROM item_event WHERE id=?
            ON CONFLICT(id) DO UPDATE SET state=excluded.state,reason=excluded.reason,retry_at=excluded.retry_at
            """, state, reason, retryAt == null ? null : Timestamp.from(retryAt), eventId);
        if (count != 1) throw new IllegalStateException("Expected one event for the review occasion");
    }
}

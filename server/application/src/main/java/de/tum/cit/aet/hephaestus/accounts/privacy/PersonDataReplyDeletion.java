package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord.Outcome;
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
 * One of Hephaestus's own Slack replies that a person's erasure deletes (#5447), with what Slack answered. The erasure
 * froze the reply when it was admitted, so the record outlives the feedback copy and the conversation rows that named it.
 * It belongs to its request and goes with the request's completion. {@link PersonDataReplyDeletions} writes it.
 */
@Entity
@Table(
        name = "person_data_reply_deletion",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_person_data_reply_deletion_request_locator",
                        columnNames = {"request_id", "locator"}))
@Getter
@Setter
public class PersonDataReplyDeletion {
    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    /** The Hephaestus workspace whose Slack connection deletes the reply. */
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** {@code slack:<team>/<channel>/<ts>?question=<entry>}: ids only, never words. */
    @Column(nullable = false, length = 512)
    private String locator;

    /** The database time of the first delete; the bounded retry ends 24 h later. */
    @Column(name = "first_attempt_at")
    private @Nullable Instant firstAttemptAt;

    /** What the delete came to; empty while it may still run. */
    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable Outcome outcome;

    /** The latest code Slack or the connection answered, from a closed set. */
    @Column(name = "last_code", length = 48)
    private @Nullable String lastCode;

    /** When an administrator resolved a reply that Hephaestus could not delete. */
    @Column(name = "resolved_at")
    private @Nullable Instant resolvedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected PersonDataReplyDeletion() {
        this.requestId = new UUID(0, 0);
        this.locator = "";
    }
}

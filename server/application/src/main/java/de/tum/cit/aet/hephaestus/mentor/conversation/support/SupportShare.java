package de.tum.cit.aet.hephaestus.mentor.conversation.support;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * One conversation turn that its person shared with one instance admin before sharing was removed (ADR 0197). No code
 * creates or opens a share. The row holds ids, times and a digest, never text. It stays for the
 * person-data export, until an erasure or {@link SupportShareRetentionSweeper} deletes it.
 */
@Entity
@Table(
        name = "support_share",
        indexes = {
            @Index(name = "idx_support_share_account", columnList = "account_id, created_at"),
            @Index(name = "idx_support_share_recipient", columnList = "recipient_account_id, expires_at"),
            @Index(name = "idx_support_share_workspace", columnList = "workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SupportShare {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** The person who shared. */
    @Column(name = "account_id", nullable = false, updatable = false)
    private Long accountId;

    /** The one instance admin who could read the share. */
    @Column(name = "recipient_account_id", nullable = false, updatable = false)
    private Long recipientAccountId;

    /** The workspace of the shared turn. It names the place; it does not make the share workspace data. */
    @Column(name = "workspace_id", nullable = false, updatable = false)
    private Long workspaceId;

    @Column(name = "turn_id", nullable = false, updatable = false)
    private UUID turnId;

    /**
     * The SHA-256 of the messages that the person confirmed, or {@code null} when the person shared only the turn's
     * diagnostics.
     */
    @Nullable
    @Column(name = "text_digest", length = 64, updatable = false)
    private String textDigest;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Nullable
    @Column(name = "revoked_at")
    private Instant revokedAt;

    @ColumnDefault("0")
    @Column(name = "read_count", nullable = false)
    private int readCount;

    @Nullable
    @Column(name = "last_read_at")
    private Instant lastReadAt;
}

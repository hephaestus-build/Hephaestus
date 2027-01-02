package de.tum.cit.aet.hephaestus.context.evidence.submission.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** The exact document that a member sent. It never changes; it goes at its expiry date or with its owner. */
@Entity
@PersonOwned
@Table(
        name = "captured_version",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_captured_version_sequence",
                    columnNames = {"work_id", "sequence_number"}),
            @UniqueConstraint(
                    name = "uk_captured_version_request",
                    columnNames = {"workspace_id", "account_id", "request_key"}),
            @UniqueConstraint(
                    name = "uk_captured_version_workspace",
                    columnNames = {"id", "workspace_id"})
        },
        indexes = {
            @Index(name = "idx_captured_version_work", columnList = "work_id, workspace_id"),
            @Index(name = "idx_captured_version_account", columnList = "account_id"),
            @Index(name = "idx_captured_version_expiry", columnList = "expires_at")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CapturedVersion {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Column(name = "work_id", nullable = false)
    private long workId;

    @Column(name = "sequence_number", nullable = false)
    private int sequenceNumber;

    @Column(name = "request_key", nullable = false)
    private UUID requestKey;

    @Column(name = "title", length = 200)
    private @Nullable String title;

    @Column(name = "content", nullable = false)
    private byte[] content;

    @Column(name = "content_sha256", nullable = false, length = 64)
    private String contentSha256;

    @Column(name = "normalizer_id", nullable = false, length = 64)
    private String normalizerId;

    @Column(name = "normalizer_version", nullable = false)
    private int normalizerVersion;

    /** How much of the work the member sent. The document cannot tell, so the same document can come with either. */
    @Enumerated(EnumType.STRING)
    @Column(name = "extent", nullable = false, length = 16)
    private CapturedExtent extent;

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
}

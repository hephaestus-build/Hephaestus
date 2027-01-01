package de.tum.cit.aet.hephaestus.context.commands.action;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

@Entity
@IdClass(CommentPlacement.Key.class)
@Table(
        name = "comment_placement",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_comment_placement_external",
                        columnNames = {"owner_id", "external_ref"}))
@Getter
class CommentPlacement {
    public record Key(long workspaceId, UUID copyId) {}

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(name = "copy_id", nullable = false)
    private UUID copyId;

    @Column(name = "owner_id", nullable = false, comment = "The piece of text that this comment is a part of.")
    private UUID ownerId;

    @Column(name = "wanted", nullable = false, length = 16)
    private String wanted;

    @Column(name = "seen", nullable = false, length = 16)
    private String seen;

    @Column(name = "state", nullable = false, length = 16)
    private String state;

    @Column(name = "readback", length = 16)
    private @Nullable String readback;

    @Column(name = "last_error", length = 512)
    private @Nullable String lastError;

    @Column(name = "stop_reason", length = 48)
    private @Nullable String stopReason;

    @Column(name = "write_started_at")
    private @Nullable Instant writeStartedAt;

    @Column(name = "write_sent_at")
    private @Nullable Instant writeSentAt;

    @Column(name = "write_key", columnDefinition = "TEXT")
    private @Nullable String writeKey;

    @Column(name = "write_marker", columnDefinition = "TEXT")
    private @Nullable String writeMarker;

    @Column(name = "external_ref", columnDefinition = "TEXT")
    private @Nullable String externalRef;

    @Column(name = "external_url", columnDefinition = "TEXT")
    private @Nullable String externalUrl;

    @Column(name = "thread_ref", columnDefinition = "TEXT")
    private @Nullable String threadRef;

    @Column(name = "edited_ref", columnDefinition = "TEXT")
    private @Nullable String editedRef;

    @Column(name = "edited_url", columnDefinition = "TEXT")
    private @Nullable String editedUrl;

    @Column(name = "observed_key", columnDefinition = "TEXT")
    private @Nullable String observedKey;

    @Column(name = "observed_marker", columnDefinition = "TEXT")
    private @Nullable String observedMarker;

    @Column(name = "posted_at")
    private @Nullable Instant postedAt;

    CommentPlacements.Receipt receipt() {
        return new CommentPlacements.Receipt(
                workspaceId,
                copyId,
                ownerId,
                wanted,
                seen,
                state,
                readback,
                lastError,
                stopReason,
                writeStartedAt,
                writeSentAt,
                writeKey,
                writeMarker,
                externalRef,
                externalUrl,
                threadRef,
                editedRef,
                editedUrl,
                observedKey,
                observedMarker,
                postedAt);
    }
}

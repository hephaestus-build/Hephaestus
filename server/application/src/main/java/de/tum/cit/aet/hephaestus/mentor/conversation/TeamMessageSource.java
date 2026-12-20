package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * One thing that a mentor message of a team thread rests on: a basis edge of the attempt that wrote it, at that edge's
 * ordinal. A row holds ids and times, never text. The database admits only a source that stands and that belongs to the
 * message's own team, and a source that rests on a submitted version only beside that version. A row goes with its
 * message.
 */
@Entity
@Table(
        name = "team_message_source",
        indexes = {
            @Index(name = "idx_team_message_source_message", columnList = "message_id, team_id, workspace_id"),
            @Index(name = "idx_team_message_source_ref", columnList = "workspace_id, kind, ref_id")
        })
@IdClass(TeamMessageSource.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamMessageSource {

    @Id
    @Column(name = "message_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID messageId;

    /** The position that the message's citations point to. */
    @Id
    @Column(name = "ordinal", nullable = false, updatable = false)
    private int ordinal;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "team_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID teamId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private TeamMessageSourceKind kind;

    /** The source's id in its canonical text form. It has no key, because the sources live in several tables. */
    @Column(name = "ref_id", nullable = false, updatable = false, length = 64)
    private String refId;

    /** Which revision of the source was read. It never derives from the source's text. */
    @Column(name = "ref_revision", nullable = false, updatable = false, length = 64)
    private String refRevision;

    /** The source's own time. */
    @Column(name = "ref_at", nullable = false, updatable = false)
    private Instant refAt;

    /** Whether the message cites the source, or only rests on it. */
    @Column(name = "cited", nullable = false, updatable = false)
    private boolean cited;

    /** With {@code anchorElementId}, where a cited result points in the work. A redaction clears both. */
    @Column(name = "anchor_snapshot_id", columnDefinition = "UUID")
    private @Nullable UUID anchorSnapshotId;

    @Column(name = "anchor_element_id", length = 255)
    private @Nullable String anchorElementId;

    public record Key(UUID messageId, int ordinal) implements Serializable {}
}

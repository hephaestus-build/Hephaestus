package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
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

/**
 * One message of a team thread, at its position {@code seq} (ADR 0165). A message changes once, when it is redacted: its
 * content goes, and the row keeps its position. The database enforces it.
 */
@Entity
@Table(
        name = "team_message",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_team_message_team",
                    columnNames = {"id", "team_id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_team_message_seq",
                    columnNames = {"thread_id", "seq"})
        },
        indexes = {@Index(name = "idx_team_message_thread", columnList = "thread_id, team_id, workspace_id")})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamMessage {

    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "team_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID teamId;

    @Column(name = "thread_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID threadId;

    @Column(name = "seq", nullable = false, updatable = false)
    private long seq;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private TeamMessageKind kind;

    /** The mentor request that wrote the message. It has no key: requests have their own retention and erasure. */
    @Column(name = "request_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID requestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, updatable = false, length = 16)
    private TeamMessageStatus status;

    @Column(name = "body", columnDefinition = "TEXT")
    private @Nullable String body;

    /** SHA-256 of the mentor's body in hex, to tell a repeated write from a different one. */
    @Column(name = "body_digest", length = 64)
    private @Nullable String bodyDigest;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "redacted_at")
    private @Nullable Instant redactedAt;
}

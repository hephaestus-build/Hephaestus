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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One message of a team thread, at its position {@code seq} (ADR 0165). A message changes once, when it is redacted: its
 * content goes, and the row keeps its position. A redacted member message also keeps no author. The database enforces
 * both, and the shapes of each kind.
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
        indexes = {
            @Index(name = "idx_team_message_thread", columnList = "thread_id, team_id, workspace_id"),
            @Index(name = "idx_team_message_author", columnList = "author_account_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamMessage {

    static final int MAX_MEMBER_BODY_LENGTH = 4000;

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

    /** The member who wrote a {@code MEMBER} message, until it is redacted. */
    @Column(name = "author_account_id")
    private @Nullable Long authorAccountId;

    /** The mentor request that wrote the message. It has no key: requests have their own retention and erasure. */
    @Column(name = "request_id", updatable = false, columnDefinition = "UUID")
    private @Nullable UUID requestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", updatable = false, length = 16)
    private @Nullable TeamMessageStatus status;

    @Column(name = "body", columnDefinition = "TEXT")
    private @Nullable String body;

    /** Notice for the author's export if the question was still waiting at the upgrade. */
    @Column(name = "question_closure", columnDefinition = "TEXT")
    private @Nullable String questionClosure;

    /** SHA-256 of the mentor's body in hex, to tell a repeated write from a different one. */
    @Column(name = "body_digest", length = 64)
    private @Nullable String bodyDigest;

    /**
     * The choice point's problem. The database admits these three ids only for a problem of the team's own result. They
     * hold no content and stay after redaction, also when the problem or its practice goes.
     */
    @Column(name = "choice_problem_id", updatable = false, columnDefinition = "UUID")
    private @Nullable UUID choiceProblemId;

    @Column(name = "choice_practice_id", updatable = false)
    private @Nullable Long choicePracticeId;

    @Column(name = "choice_problem_identity", updatable = false, columnDefinition = "TEXT")
    private @Nullable String choiceProblemIdentity;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "choice", columnDefinition = "jsonb")
    private @Nullable JsonNode choice;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "revisits", columnDefinition = "jsonb")
    private @Nullable JsonNode revisits;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "redacted_at")
    private @Nullable Instant redactedAt;
}

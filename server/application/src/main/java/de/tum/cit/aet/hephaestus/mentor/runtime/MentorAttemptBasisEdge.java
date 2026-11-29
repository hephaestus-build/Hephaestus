package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** One row that an attempt read: its kind, id, revision and time. It holds no text. */
@Entity
@PersonOwned
@Table(
        name = "mentor_attempt_basis_edge",
        indexes = {
            @Index(name = "idx_mentor_attempt_basis_edge_basis", columnList = "account_id, owner_kind, attempt_id"),
            @Index(name = "idx_mentor_attempt_basis_edge_team", columnList = "team_id, workspace_id, attempt_id")
        })
@IdClass(MentorAttemptBasisEdge.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorAttemptBasisEdge {
    @Id
    private UUID attemptId;

    @Id
    private int ordinal;

    /** The attempt's account. Only a team's review attempt has none. */
    private @Nullable Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OwnerKind ownerKind;

    /** The owning team, set only for a {@link OwnerKind#TEAM} row. */
    private @Nullable UUID teamId;

    /** The team's workspace, which a team's row always names. */
    private @Nullable Long workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Kind kind;

    /** The canonical text of the row's id, as the message store keeps it. */
    @Column(nullable = false, length = 64)
    private String refId;

    @Column(length = 64)
    private @Nullable String refRevision;

    private @Nullable Instant refAt;

    /**
     * Whether the edge is subject to the team packet's boundary: a thread message, the question, a summary and its
     * coverage, or the previous review and its rows. A current decision, current guidance and the current review are
     * not. The commit requires every bounded edge at or after the boundary.
     */
    private boolean bounded;

    /**
     * What the edge names: a review's result, problem or review, a decision, a message, a summary, advice, a handoff
     * or a version.
     */
    public enum Kind {
        RESULT,
        PROBLEM,
        REVIEW,
        DECISION,
        MESSAGE,
        SUMMARY,
        ADVICE,
        HANDOFF,
        VERSION
    }

    @Getter
    @EqualsAndHashCode
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    @AllArgsConstructor
    public static class Key implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        // Hibernate fills the key through the no-argument constructor.
        private @Nullable UUID attemptId;
        private int ordinal;
    }
}

package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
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
            @Index(name = "idx_mentor_attempt_basis_edge_board", columnList = "board_id, workspace_id, attempt_id")
        })
@IdClass(MentorAttemptBasisEdge.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorAttemptBasisEdge {
    @Id
    private UUID attemptId;

    @Id
    private int ordinal;

    /** The attempt's account. Only a board's review attempt has none. */
    private @Nullable Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OwnerKind ownerKind;

    /** The owning board, set only for a {@link OwnerKind#BOARD} row. */
    private @Nullable Long boardId;

    /** The board's workspace, which a board's row always names. */
    private @Nullable Long workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private BasisKind kind;

    /** The canonical text of the row's id, as the message store keeps it. */
    @Column(nullable = false, length = 64)
    private String refId;

    @Column(length = 64)
    private @Nullable String refRevision;

    private @Nullable Instant refAt;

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

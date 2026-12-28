package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * What one attempt read, recorded when it reads: its edges name each row by id, revision and time, never by text. A
 * later read compares them to find a withdrawn, expired or erased source. The attempt's deletion removes it.
 */
@Entity
@PersonOwned
@Table(
        name = "mentor_attempt_basis",
        uniqueConstraints = {
            // A reference names its owner too: the account and owner kind, and a board row's board and workspace.
            @UniqueConstraint(
                    name = "uk_mentor_attempt_basis_owner_kind",
                    columnNames = {"account_id", "owner_kind", "attempt_id"}),
            @UniqueConstraint(
                    name = "uk_mentor_attempt_basis_board",
                    columnNames = {"board_id", "workspace_id", "attempt_id"})
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorAttemptBasis {
    @Id
    private UUID attemptId;

    /** The attempt's account. Only a board's review attempt has none. */
    private @Nullable Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OwnerKind ownerKind;

    /** The owning board, set only for a {@link OwnerKind#BOARD} row. */
    private @Nullable Long boardId;

    /** The board's workspace, which a board's row always names. */
    private @Nullable Long workspaceId;

    /** The oldest time among the edges, so a retention pass can find a basis that it outlived. */
    private @Nullable Instant oldestEdgeAt;

    @Column(nullable = false)
    private Instant recordedAt;
}

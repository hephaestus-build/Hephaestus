package de.tum.cit.aet.hephaestus.mentor.runtime;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * The ordering lock of a board, as {@link MentorOwner} is a person's: a board's commitment and control
 * transitions lock it at the same step. It holds no person data, and the board's or the workspace's deletion removes it.
 */
@Entity
@Table(
        name = "mentor_board_owner",
        indexes = @Index(name = "idx_mentor_board_owner_workspace", columnList = "workspace_id"))
@IdClass(MentorBoardOwner.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorBoardOwner {
    @Id
    private long workspaceId;

    @Id
    private long boardId;

    @Getter
    @EqualsAndHashCode
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    @AllArgsConstructor
    public static class Key implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        private long workspaceId;
        // Hibernate fills the key through the no-argument constructor.
        private long boardId;
    }
}

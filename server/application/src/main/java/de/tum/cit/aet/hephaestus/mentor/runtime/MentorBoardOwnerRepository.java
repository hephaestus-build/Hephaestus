package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** A board's ordering row ({@link MentorBoardOwner}): its one writer and its lock. */
@WorkspaceAgnostic("The statement names the board's workspace; row-level security scopes it to the bound board")
interface MentorBoardOwnerRepository extends Repository<MentorBoardOwner, MentorBoardOwner.Key> {
    /** A board gets its row with its first work; a row that stands stays. The caller holds the board's binding. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_board_owner(workspace_id, board_id) VALUES (:workspace, :board)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int upsert(@Param("workspace") long workspace, @Param("board") long board);

    /** The board's serialization row, or nothing while another transition holds it. */
    @Query(value = """
            SELECT board_id FROM mentor_board_owner WHERE workspace_id = :workspace AND board_id = :board
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<Long> lockOrSkip(@Param("workspace") long workspace, @Param("board") long board);
}

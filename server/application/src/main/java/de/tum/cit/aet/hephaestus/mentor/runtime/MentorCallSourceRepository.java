package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The owner of a leased mentor attempt, read before any owner is bound: only the definer function can read it.
 */
@WorkspaceAgnostic("It reads one attempt by its id and lease epoch, before the caller can know whose it is")
interface MentorCallSourceRepository extends Repository<MentorAttempt, UUID> {
    @Query(value = """
            SELECT board_id AS "boardId",
                workspace_id AS "workspaceId", review_id AS "reviewId"
            FROM public.mentor_call_source(:attempt, :epoch)
            WHERE owner_kind = 'BOARD' AND review_id IS NOT NULL
            """, nativeQuery = true)
    Optional<Row> source(@Param("attempt") UUID attempt, @Param("epoch") long epoch);

    interface Row {
        long getBoardId();

        Long getWorkspaceId();

        UUID getReviewId();
    }
}

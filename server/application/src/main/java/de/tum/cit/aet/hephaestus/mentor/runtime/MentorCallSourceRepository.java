package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The owner of a leased mentor attempt, read before any owner is bound: only the definer function can read it. */
@WorkspaceAgnostic("It reads one attempt by its id and lease epoch, before the caller can know whose it is")
interface MentorCallSourceRepository extends Repository<MentorAttempt, UUID> {
    @Query(value = """
            SELECT owner_kind AS "ownerKind", account_id AS "accountId", team_id AS "teamId",
                workspace_id AS "workspaceId", review_id AS "reviewId", work_place_id AS "workPlaceId"
            FROM public.mentor_call_source(:attempt, :epoch)
            """, nativeQuery = true)
    Optional<Row> source(@Param("attempt") UUID attempt, @Param("epoch") long epoch);

    interface Row {
        String getOwnerKind();

        @Nullable
        Long getAccountId();

        @Nullable
        UUID getTeamId();

        @Nullable
        Long getWorkspaceId();

        @Nullable
        UUID getReviewId();

        @Nullable
        Long getWorkPlaceId();
    }
}

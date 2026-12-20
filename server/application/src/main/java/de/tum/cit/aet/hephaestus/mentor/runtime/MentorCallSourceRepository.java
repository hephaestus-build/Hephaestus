package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The owner of a leased mentor attempt, read before any owner is bound: only the definer function can read it. {@code now}
 * is the Clock's time, which judges a work place's lease. A person's or a team's lease is judged by the database clock.
 */
@WorkspaceAgnostic("It reads one attempt by its id and lease epoch, before the caller can know whose it is")
interface MentorCallSourceRepository extends Repository<MentorAttempt, UUID> {
    @Query(value = """
            SELECT owner_kind AS "ownerKind", account_id AS "accountId", team_id AS "teamId",
                workspace_id AS "workspaceId", review_id AS "reviewId", work_place_id AS "workPlaceId"
            FROM public.mentor_call_source(:attempt, :epoch, CAST(:now AS timestamptz))
            """, nativeQuery = true)
    Optional<Row> source(@Param("attempt") UUID attempt, @Param("epoch") long epoch, @Param("now") Instant now);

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

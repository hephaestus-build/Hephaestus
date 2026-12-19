package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamAudience;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ResultHistoryRepository extends Repository<Result, UUID> {
    String HISTORY = "SELECT r.* FROM result r JOIN practice_version v ON v.id=r.practice_version_id AND"
            + " v.workspace_id=r.workspace_id JOIN item i ON i.id=r.item_id AND i.workspace_id=r.workspace_id"
            + " JOIN review q ON q.id=r.review_id AND q.workspace_id=r.workspace_id"
            + " WHERE r.workspace_id=:workspaceId AND r.item_version IS NOT NULL";
    String NEWEST_FIRST = " ORDER BY r.recorded_at DESC,r.id::text DESC";

    @Query(
            value = HISTORY + " AND q." + TeamAudience.REVIEW + " AND r.person_account_id=:accountId"
                    + " AND r.recorded_at>=:since" + NEWEST_FIRST,
            nativeQuery = true)
    List<Result> forDeveloper(long workspaceId, long accountId, Instant since, Pageable page);

    @Query(
            value = HISTORY + " AND q." + TeamAudience.REVIEW + " AND r.item_id=:itemId AND r.practice_id=:practiceId"
                    + NEWEST_FIRST,
            nativeQuery = true)
    List<Result> forItem(long workspaceId, long itemId, long practiceId, Pageable page);

    /** The history that {@code reviewId}'s assignment may read: results of reviews with its team, or with none. */
    @Query(
            value = HISTORY + " AND r.item_id=:itemId AND r.practice_id=:practiceId"
                    + " AND r.person_account_id IS NOT DISTINCT FROM CAST(:accountId AS bigint)"
                    + " AND EXISTS(SELECT 1 FROM review reader WHERE reader.id=:reviewId"
                    + " AND reader.workspace_id=r.workspace_id"
                    + " AND reader.audience_team_id IS NOT DISTINCT FROM q.audience_team_id)" + NEWEST_FIRST,
            nativeQuery = true)
    List<Result> forAssignment(
            long workspaceId, UUID reviewId, long itemId, long practiceId, @Nullable Long accountId, Pageable page);
}

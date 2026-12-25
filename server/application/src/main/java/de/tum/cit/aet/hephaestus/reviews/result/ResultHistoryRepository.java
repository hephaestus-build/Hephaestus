package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ResultHistoryRepository extends Repository<Result, UUID> {
    String HISTORY = "SELECT r.* FROM result r"
            + " JOIN item i ON i.id=r.item_id AND i.workspace_id=r.workspace_id"
            + " JOIN review q ON q.id=r.review_id AND q.workspace_id=r.workspace_id"
            + " WHERE r.workspace_id=:workspaceId AND r.item_version IS NOT NULL AND r.practice_version_id IS NOT NULL";
    String NEWEST_FIRST = " ORDER BY r.recorded_at DESC,r.id::text DESC";

    @Query(
            value = HISTORY + " AND " + TeamAudience.REVIEW_Q + " AND r.person_account_id=:accountId"
                    + " AND r.recorded_at>=:since" + NEWEST_FIRST,
            nativeQuery = true)
    List<Result> forDeveloper(long workspaceId, long accountId, Instant since, Pageable page);

    @Query(
            value = HISTORY + " AND " + TeamAudience.REVIEW_Q + " AND r.item_id=:itemId AND r.practice_id=:practiceId"
                    + NEWEST_FIRST,
            nativeQuery = true)
    List<Result> forItem(long workspaceId, long itemId, long practiceId, Pageable page);
}

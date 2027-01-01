package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface CheckHistoryRepository extends Repository<ReviewCheck, UUID> {
    String HISTORY = "SELECT r.* FROM review_check r"
            + " JOIN review q ON q.id=r.review_id AND q.workspace_id=r.workspace_id"
            + " WHERE r.workspace_id=:workspaceId AND r.revision IS NOT NULL AND r.practice_version_id IS NOT NULL";
    String NEWEST_FIRST = " ORDER BY r.recorded_at DESC,r.id::text DESC";

    @Query(
            value = HISTORY + " AND " + BoardAudience.REVIEW_Q + " AND r.about_account_id=:accountId"
                    + " AND r.recorded_at>=:since" + NEWEST_FIRST,
            nativeQuery = true)
    List<ReviewCheck> forDeveloper(long workspaceId, long accountId, Instant since, Pageable page);

    @Query(
            value = HISTORY + " AND " + BoardAudience.REVIEW_Q + " AND r.item_id=:itemId AND r.practice_id=:practiceId"
                    + NEWEST_FIRST,
            nativeQuery = true)
    List<ReviewCheck> forItem(long workspaceId, long itemId, long practiceId, Pageable page);
}

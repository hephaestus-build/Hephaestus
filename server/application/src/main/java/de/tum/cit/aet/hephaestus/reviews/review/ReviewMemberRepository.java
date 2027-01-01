package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ReviewMemberRepository extends Repository<Review, UUID> {
    @Query(
            value = "SELECT account_id FROM membership WHERE workspace_id=:ws AND account_id IN (:ids)"
                    + " AND joined_at IS NOT NULL",
            nativeQuery = true)
    List<Long> memberAccountIds(long ws, Collection<Long> ids);
}

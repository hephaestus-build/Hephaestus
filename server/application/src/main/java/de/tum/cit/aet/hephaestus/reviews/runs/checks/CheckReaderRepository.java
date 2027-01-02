package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The checks that {@link CheckRule} decides on: those about the reader, and those about the work. */
@RawCheckAccess
@Transactional(readOnly = true)
interface CheckReaderRepository extends Repository<ReviewCheck, UUID> {
    /**
     * ReviewCheck {@code r} is about the work and was not recorded while the practice's feedback was off. A check without an
     * account can also be about a person whom nobody knew, so its practice must be about the work.
     */
    String ABOUT_WORK = "(r.about_account_id IS NULL AND EXISTS (SELECT 1 FROM review work_review"
            + " JOIN review_practice given ON given.review_id = work_review.id"
            + " AND given.workspace_id = work_review.workspace_id AND given.practice_id = r.practice_id"
            + " WHERE work_review.id = r.review_id AND work_review.workspace_id = r.workspace_id"
            + " AND work_review.kind = 'ITEM' AND given.about IS NULL"
            + " AND given.sealed_feedback_mode IS NOT NULL AND given.sealed_feedback_mode <> 'OFF'))";

    String CANDIDATE = "(" + BoardAudience.CHECK + " AND (r.about_account_id = :reader OR " + ABOUT_WORK + "))";

    @Query(
            value = "SELECT r.* FROM review_check r WHERE r.workspace_id = :workspaceId AND r.id = :id AND "
                    + CANDIDATE,
            nativeQuery = true)
    Optional<ReviewCheck> find(
            @Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("reader") long reader);

    /** Of each item, the candidates of the newest complete review that has one, oldest first. */
    @Query(
            value = "SELECT r.* FROM review_check r JOIN (SELECT ranked.id FROM (SELECT r.id, dense_rank() OVER"
                    + " (PARTITION BY r.item_id ORDER BY v.ordered_at DESC, v.id DESC) AS position"
                    + " FROM review_check r JOIN review v ON v.workspace_id = r.workspace_id AND v.id = r.review_id"
                    + " AND v.item_id = r.item_id"
                    + " WHERE r.workspace_id = :workspaceId AND r.item_id IN (:itemIds)"
                    + " AND v.kind = 'ITEM' AND v.status = 'COMPLETE' AND " + CANDIDATE
                    + ") ranked WHERE ranked.position = 1) newest ON newest.id = r.id"
                    + " WHERE r.workspace_id = :workspaceId ORDER BY r.recorded_at, r.id",
            nativeQuery = true)
    List<ReviewCheck> findNewestOnItems(
            @Param("workspaceId") long workspaceId,
            @Param("itemIds") Collection<Long> itemIds,
            @Param("reader") long reader);
}

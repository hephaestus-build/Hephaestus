package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ReviewBatchTargetRepository extends JpaRepository<ReviewBatchTarget, ReviewBatchTarget.Id> {
    List<ReviewBatchTarget> findByWorkspaceIdAndBatchIdAndItemIdGreaterThanOrderByItemIdAsc(
            long workspaceId, UUID batchId, long afterItemId, Pageable page);

    List<ReviewBatchTarget> findByWorkspaceIdAndBatchIdOrderByItemIdAsc(long workspaceId, UUID batchId);
}

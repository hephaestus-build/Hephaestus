package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class ReviewKeyLockService implements ReviewKeyLock {
    private final ReviewRepository reviews;

    @Override
    public Optional<ReviewStatus> tryHoldKey(long workspaceId, UUID reviewId) {
        return reviews.tryHoldKey(workspaceId, reviewId).map(ReviewStatus::valueOf);
    }
}

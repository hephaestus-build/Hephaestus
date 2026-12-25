package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.composition.CompositionRecordRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.PublicReviewTimes;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tells Reviews when the Mentor accepted the public composition of a review. It reads the record's repository alone, so
 * that Reviews can reach it while it builds its own beans.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class MentorPublicReviewTimes implements PublicReviewTimes {
    private final CompositionRecordRepository records;
    private final OwnerScope owners;

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Instant> acceptedAt(long workspaceId, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return Map.of();
        owners.ofWorkspaceJob(workspaceId);
        return records.acceptances(workspaceId, reviewIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        CompositionRecordRepository.Acceptance::getReviewId,
                        CompositionRecordRepository.Acceptance::getAcceptedAt));
    }
}

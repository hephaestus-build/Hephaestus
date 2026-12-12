package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.TeamReviewOutputService;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewResultDTO;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The one implementation of the team review observations read: the member route's guarded page, as neutral rows. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamReviewObservationsAdapter implements TeamReviewObservations {
    private final TeamReviewOutputService reviews;

    @Override
    @Transactional(readOnly = true)
    public Optional<Page> read(long workspaceId, UUID reviewId, long accountId, @Nullable String cursor, int size) {
        return reviews.page(workspaceId, reviewId, accountId, cursor, size)
                .map(page -> new Page(
                        reviewId,
                        page.teamId(),
                        page.status().name(),
                        page.evidenceAvailable(),
                        page.observations().stream()
                                .map(TeamReviewObservationsAdapter::observation)
                                .toList(),
                        page.nextCursor()));
    }

    private static Observation observation(ReviewResultDTO result) {
        return new Observation(
                result.id(),
                result.practiceSlug(),
                result.practiceName(),
                result.outcome().name(),
                result.summary(),
                result.recordedAt(),
                result.problems().stream()
                        .map(problem ->
                                new Problem(problem.id(), problem.severity().name(), problem.summary()))
                        .toList(),
                result.anchors().stream()
                        .map(anchor -> new Anchor(anchor.versionId(), anchor.snapshotId(), anchor.elementId()))
                        .toList());
    }
}

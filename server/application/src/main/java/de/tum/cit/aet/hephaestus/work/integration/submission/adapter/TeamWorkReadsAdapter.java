package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamWorkReads;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamWorkReadsAdapter implements TeamWorkReads {
    private final TeamSubmissions submissions;
    private final TeamReviewObservations reviews;

    @Override
    public boolean admits(long workspaceId, UUID teamId, long accountId) {
        return submissions.admits(new Sender(workspaceId, teamId, accountId));
    }

    @Override
    public List<TeamItem> items(long workspaceId, UUID teamId, long accountId) {
        return submissions.items(new Sender(workspaceId, teamId, accountId)).stream()
                .map(item -> new TeamItem(
                        item.itemId(),
                        item.kind().value(),
                        item.title(),
                        item.newestVersionId(),
                        item.newestSequence(),
                        item.newestSubmittedAt()))
                .toList();
    }

    @Override
    public Map<Long, LatestReview> latestReviews(
            long workspaceId, UUID teamId, long accountId, Collection<Long> itemIds) {
        return reviews.latest(workspaceId, teamId, accountId, itemIds).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> {
                    var review = entry.getValue();
                    return new LatestReview(
                            review.reviewId(),
                            review.versionId(),
                            review.sequence(),
                            review.status(),
                            review.evidenceAvailable(),
                            review.requestedAt());
                }));
    }
}

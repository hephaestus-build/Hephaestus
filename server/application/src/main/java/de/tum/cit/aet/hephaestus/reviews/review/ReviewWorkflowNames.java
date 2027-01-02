package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewWorkflowDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The Workflows of a Review as a page shows them, each with the name of the version that the Review used. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewWorkflowNames {
    private final ReviewWorkflows workflows;
    private final WorkflowsInUse versions;

    public List<ReviewWorkflowDTO> of(Review review, boolean ownPage) {
        return of(review.getWorkspaceId(), List.of(review.getId()), ownPage).getOrDefault(review.getId(), List.of());
    }

    /** @param ownPage whether a person reads it on their own page, which shows no reason that only an admin can act on */
    public Map<UUID, List<ReviewWorkflowDTO>> of(long workspaceId, Collection<UUID> reviews, boolean ownPage) {
        var selected = workflows.of(workspaceId, reviews);
        var names = versions.names(
                workspaceId,
                selected.values().stream()
                        .flatMap(List::stream)
                        .map(ReviewWorkflows.Selected::versionId)
                        .collect(Collectors.toSet()));
        return selected.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        entry -> entry.getValue().stream()
                                .map(one -> new ReviewWorkflowDTO(
                                        one.key(),
                                        names.getOrDefault(one.versionId(), one.key()),
                                        one.state(),
                                        ownPage
                                                ? ReviewWithholdings.outsideAdministration(one.reason())
                                                : one.reason()))
                                .toList()));
    }
}

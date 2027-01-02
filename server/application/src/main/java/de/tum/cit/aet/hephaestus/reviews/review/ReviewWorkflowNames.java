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
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The Workflows of a Review as a page shows them, each with the name of the version that the Review used. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewWorkflowNames {
    /** What a reader gets for each reason of {@link #PERSONAL}. */
    public static final String NOT_REVIEWED = "NOT_REVIEWED";

    /**
     * The reasons that can come from the choice of a person. On work with one author they point to that person. A role
     * that nobody holds reads the same, so that the general value gives no hint.
     */
    private static final Set<String> PERSONAL = Set.of(
            ReviewWithholdings.AI_NOT_ALLOWED,
            ReviewWithholdings.CONSENT_WITHHELD,
            ReviewWithholdings.ROLE_UNAVAILABLE,
            // A run may not read a part of the work, or not keep an answer.
            "WITHHELD");

    private final ReviewWorkflows workflows;
    private final WorkflowsInUse versions;

    /** @param trueReasons only for an admin of the workspace who can open the work */
    public List<ReviewWorkflowDTO> of(Review review, boolean trueReasons) {
        return of(review.getWorkspaceId(), List.of(review.getId()), trueReasons)
                .getOrDefault(review.getId(), List.of());
    }

    /** For a list, which does not ask whether the reader can open each work. */
    public Map<UUID, List<ReviewWorkflowDTO>> of(long workspaceId, Collection<UUID> reviews) {
        return of(workspaceId, reviews, false);
    }

    private Map<UUID, List<ReviewWorkflowDTO>> of(long workspaceId, Collection<UUID> reviews, boolean trueReasons) {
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
                                        trueReasons ? one.reason() : general(one.reason())))
                                .toList()));
    }

    private static @Nullable String general(@Nullable String reason) {
        return reason != null && PERSONAL.contains(reason) ? NOT_REVIEWED : reason;
    }
}

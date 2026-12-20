package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultQueryService;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewBoundResultDTO;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackViewsService implements FeedbackViews {
    private final ResultViewQuery views;
    private final ReviewResultQueryService presentation;

    @Override
    public List<ReviewBoundResultDTO> bound(
            long workspaceId, Collection<ResultFacts> facts, Set<UUID> permitted, List<UUID> orderedIds) {
        var resultViews = views.views(workspaceId, facts).stream()
                .collect(Collectors.toMap(view -> view.result().id(), view -> view));
        return orderedIds.stream()
                .map(id -> presentation.bound(Objects.requireNonNull(resultViews.get(id)), permitted.contains(id)))
                .toList();
    }
}

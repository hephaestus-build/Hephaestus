package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileChangeQuery;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileEvidence;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultQueryService;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewBoundResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private final ResultPresentation results;

    @Override
    public List<ReviewBoundResultDTO> bound(
            long workspaceId, Collection<ResultFacts> facts, Set<UUID> permitted, List<UUID> orderedIds) {
        var resultViews = views.views(workspaceId, facts).stream()
                .collect(Collectors.toMap(view -> view.result().id(), view -> view));
        return orderedIds.stream()
                .map(id -> presentation.bound(Objects.requireNonNull(resultViews.get(id)), permitted.contains(id)))
                .toList();
    }

    @Override
    public List<Currentness> currentness(long workspaceId, Collection<ResultFacts> facts) {
        return views.views(workspaceId, facts).stream()
                .map(results::currentness)
                .toList();
    }

    @Override
    public Map<UUID, WorkResolution> opportunities(
            long workspaceId, Collection<ResultFacts> allowed, List<OpportunityRequest> requests) {
        var opportunities = views.viewsOnDemand(workspaceId, allowed);
        Map<UUID, WorkResolution> resolved = new LinkedHashMap<>();
        for (OpportunityRequest request : requests) {
            var current = opportunities.stream()
                    .filter(view -> view.result().practiceId() == request.practiceId())
                    .filter(view -> Objects.equals(view.result().developerId(), request.developerId()))
                    .toList();
            resolved.put(
                    request.feedbackId(),
                    WorkResolution.Opportunities.of(current, Instant.EPOCH).resolve(request.preparedAt()));
        }
        return resolved;
    }

    @Override
    public List<ProfileEvidence> profile(long workspaceId, Collection<ResultFacts> facts) {
        return views.viewsOnDemand(workspaceId, facts).stream()
                .map(ProfileChangeQuery::evidence)
                .toList();
    }
}

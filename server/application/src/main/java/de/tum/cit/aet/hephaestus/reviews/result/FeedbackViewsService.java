package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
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
    private final ResultRepository stored;
    private final ProblemRecords records;

    @Override
    public List<ReviewBoundResultDTO> bound(
            long workspaceId, Collection<ResultFacts> facts, Set<UUID> permitted, List<UUID> orderedIds) {
        var resultViews = views.views(workspaceId, facts).stream()
                .collect(Collectors.toMap(view -> view.result().id(), view -> view));
        var severities = records.worstSeen(workspaceId, orderedIds);
        return orderedIds.stream()
                .map(id -> presentation.bound(
                        Objects.requireNonNull(resultViews.get(id)), permitted.contains(id), severities.get(id)))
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
        // A result that a newer one replaced is no opportunity: the newer one says what the work shows.
        var replaced = allowed.isEmpty()
                ? Set.<UUID>of()
                : Set.copyOf(stored.findReplacedIds(
                        workspaceId,
                        allowed.stream().map(ResultFacts::id).distinct().toArray(UUID[]::new)));
        var opportunities = views.viewsOnDemand(
                workspaceId,
                allowed.stream().filter(row -> !replaced.contains(row.id())).toList());
        Map<UUID, WorkResolution> resolved = new LinkedHashMap<>();
        for (OpportunityRequest request : requests) {
            var current = opportunities.stream()
                    .filter(view -> view.result().practiceId() == request.practiceId())
                    .filter(view -> Objects.equals(view.result().about().accountId(), request.developerId()))
                    .toList();
            resolved.put(
                    request.feedbackId(),
                    WorkResolution.Opportunities.of(current, Instant.EPOCH).resolve(request.preparedAt()));
        }
        return resolved;
    }
}

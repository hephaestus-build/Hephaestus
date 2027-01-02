package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.dto.ReviewBoundCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.ReviewCheckQueryService;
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
    private final CheckViewQuery views;
    private final ReviewCheckQueryService presentation;
    private final CheckPresentation checks;
    private final CheckRepository stored;
    private final ProblemRecords records;

    @Override
    public List<ReviewBoundCheckDTO> bound(
            long workspaceId, Collection<CheckFacts> facts, Set<UUID> permitted, List<UUID> orderedIds) {
        var checkViews = views.views(workspaceId, facts).stream()
                .collect(Collectors.toMap(view -> view.check().id(), view -> view));
        var severities = records.worstSeen(workspaceId, orderedIds);
        return orderedIds.stream()
                .map(id -> presentation.bound(
                        Objects.requireNonNull(checkViews.get(id)), permitted.contains(id), severities.get(id)))
                .toList();
    }

    @Override
    public List<Currentness> currentness(long workspaceId, Collection<CheckFacts> facts) {
        return views.views(workspaceId, facts).stream().map(checks::currentness).toList();
    }

    @Override
    public Map<UUID, WorkResolution> opportunities(
            long workspaceId, Collection<CheckFacts> allowed, List<OpportunityRequest> requests) {
        // A check that a newer one replaced is no opportunity: the newer one says what the work shows.
        var replaced = allowed.isEmpty()
                ? Set.<UUID>of()
                : Set.copyOf(stored.findReplacedIds(
                        workspaceId,
                        allowed.stream().map(CheckFacts::id).distinct().toArray(UUID[]::new)));
        var opportunities = views.viewsOnDemand(
                workspaceId,
                allowed.stream().filter(row -> !replaced.contains(row.id())).toList());
        Map<UUID, WorkResolution> resolved = new LinkedHashMap<>();
        for (OpportunityRequest request : requests) {
            var current = opportunities.stream()
                    .filter(view -> view.check().practiceId() == request.practiceId())
                    .filter(view -> Objects.equals(view.check().about().accountId(), request.developerId()))
                    .toList();
            resolved.put(
                    request.feedbackId(),
                    WorkResolution.Opportunities.of(current, Instant.EPOCH).resolve(request.preparedAt()));
        }
        return resolved;
    }
}

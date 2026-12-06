package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackBasisDTO;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.practices.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.ReviewResultQueryService;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackBasisRead {
    static final String PAGE_STAFF_BASIS = "pageStaffBasis";
    private static final JsonMapper JSON = new JsonMapper();

    private final FeedbackBasisRepository basis;
    private final ResultRepository results;
    private final ResultViewQuery views;
    private final ResultVisibilityPolicy evidence;
    private final ReviewResultQueryService presentation;

    public record Snapshot(
            List<FeedbackBasisRepository.ReadRow> edges, List<Result> results, Set<UUID> permitted, boolean readable) {
        public Snapshot {
            edges = List.copyOf(edges);
            results = List.copyOf(results);
            permitted = Set.copyOf(permitted);
        }
    }

    public Snapshot read(Feedback feedback) {
        return Objects.requireNonNull(
                readAll(feedback.getWorkspaceId(), List.of(feedback)).get(feedback.getId()));
    }

    public Map<UUID, Snapshot> readAll(long workspaceId, List<Feedback> feedback) {
        if (feedback.isEmpty()) return Map.of();
        var feedbackIds = feedback.stream().map(Feedback::getId).toList();
        var byFeedback = basis.findReadRows(workspaceId, feedbackIds).stream()
                .collect(Collectors.groupingBy(FeedbackBasisRepository.ReadRow::feedbackId));
        var projectedPages = new HashSet<UUID>();
        for (var row : feedback) {
            var stored = row.getComposition().path(PAGE_STAFF_BASIS);
            if (row.getDestination() != FeedbackDestination.PRACTICE_PAGE || !stored.isArray()) continue;
            var projected = new ArrayList<FeedbackBasisRepository.ReadRow>();
            for (var edge : stored) {
                var input = JSON.treeToValue(edge, FeedbackBasisInput.class);
                projected.add(new FeedbackBasisRepository.ReadRow(
                        row.getId(), input.resultId(), input.problemId(), input.ordinal()));
            }
            byFeedback.put(row.getId(), projected);
            projectedPages.add(row.getId());
        }
        var ids = byFeedback.values().stream()
                .flatMap(List::stream)
                .map(FeedbackBasisRepository.ReadRow::resultId)
                .distinct()
                .toList();
        var support = ids.isEmpty() ? List.<Result>of() : results.findByWorkspaceIdAndIdIn(workspaceId, ids);
        var permitted = evidence.permitsHistory(
                workspaceId, support.stream().map(Result::facts).toList(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var byResult = support.stream().collect(Collectors.toMap(Result::getId, Function.identity()));
        Map<UUID, Snapshot> snapshots = new LinkedHashMap<>();
        for (var row : feedback) {
            var selected = byFeedback.getOrDefault(row.getId(), List.of());
            if (projectedPages.contains(row.getId()))
                selected = selected.stream()
                        .filter(edge -> {
                            var result = byResult.get(edge.resultId());
                            return result != null && Objects.equals(result.getDeveloperId(), row.getDeveloperId());
                        })
                        .toList();
            var resultIds = selected.stream()
                    .map(FeedbackBasisRepository.ReadRow::resultId)
                    .distinct()
                    .toList();
            var selectedResults = resultIds.stream()
                    .map(byResult::get)
                    .filter(Objects::nonNull)
                    .toList();
            var selectedPermitted =
                    resultIds.stream().filter(permitted::contains).collect(Collectors.toSet());
            snapshots.put(
                    row.getId(),
                    new Snapshot(
                            selected,
                            selectedResults,
                            selectedPermitted,
                            !selected.isEmpty()
                                    && selectedResults.size() == resultIds.size()
                                    && selectedPermitted.containsAll(resultIds)));
        }
        return snapshots;
    }

    public List<FeedbackBasisDTO> bound(long workspaceId, Snapshot snapshot) {
        var resultViews = views
                .views(
                        workspaceId,
                        snapshot.results().stream().map(Result::facts).toList())
                .stream()
                .collect(Collectors.toMap(view -> view.result().id(), view -> view));
        return snapshot.edges().stream()
                .map(edge -> new FeedbackBasisDTO(
                        edge.resultId(),
                        edge.problemId(),
                        edge.ordinal(),
                        presentation.bound(
                                Objects.requireNonNull(resultViews.get(edge.resultId())),
                                snapshot.permitted().contains(edge.resultId()))))
                .toList();
    }
}

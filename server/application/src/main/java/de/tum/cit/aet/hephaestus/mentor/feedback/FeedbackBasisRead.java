package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackBasisDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewBoundResultDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What staff read of the results behind a piece of feedback. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackBasisRead {
    private final FeedbackBasisRepository basis;
    private final ResultFactsQuery results;
    private final ResultVisibilityPolicy evidence;
    private final FeedbackViews views;

    /**
     * The bindings of one piece that staff may read. {@code readable} is about every result behind the piece, also
     * those that staff may not read: the text on the work stays hidden while the evidence of any of them is withheld.
     */
    public record Snapshot(
            List<FeedbackBasisRepository.ReadRow> edges,
            List<ResultFacts> results,
            Set<UUID> permitted,
            boolean readable) {
        public Snapshot {
            edges = List.copyOf(edges);
            results = List.copyOf(results);
            permitted = Set.copyOf(permitted);
        }
    }

    public Snapshot read(long workspaceId, UUID feedbackId) {
        return Objects.requireNonNull(readAll(workspaceId, List.of(feedbackId)).get(feedbackId));
    }

    public Map<UUID, Snapshot> readAll(long workspaceId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) return Map.of();
        var edges = basis.findReadRows(workspaceId, feedbackIds);
        var ids = edges.stream()
                .map(FeedbackBasisRepository.ReadRow::resultId)
                .distinct()
                .toList();
        var support = ids.isEmpty() ? List.<ResultFacts>of() : results.facts(workspaceId, ids);
        var permitted = evidence.permitsHistory(workspaceId, support, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var staff = results.readableByStaff(workspaceId, ids);
        var byResult = support.stream().collect(Collectors.toMap(ResultFacts::id, Function.identity()));
        var byFeedback = edges.stream().collect(Collectors.groupingBy(FeedbackBasisRepository.ReadRow::feedbackId));
        Map<UUID, Snapshot> snapshots = new LinkedHashMap<>();
        for (var id : feedbackIds) {
            var selected = byFeedback.getOrDefault(id, List.of());
            var resultIds = selected.stream()
                    .map(FeedbackBasisRepository.ReadRow::resultId)
                    .distinct()
                    .toList();
            // Decided on the whole basis, before the results that staff may not read go.
            boolean readable = !resultIds.isEmpty()
                    && byResult.keySet().containsAll(resultIds)
                    && permitted.containsAll(resultIds);
            var shown = resultIds.stream().filter(staff::contains).toList();
            snapshots.put(
                    id,
                    new Snapshot(
                            selected.stream()
                                    .filter(edge -> staff.contains(edge.resultId()))
                                    .toList(),
                            shown.stream()
                                    .map(byResult::get)
                                    .filter(Objects::nonNull)
                                    .toList(),
                            shown.stream().filter(permitted::contains).collect(Collectors.toSet()),
                            readable));
        }
        return snapshots;
    }

    /** The bindings numbered in their order, so that a gap does not tell of one that staff may not read. */
    public List<FeedbackBasisDTO> bound(long workspaceId, Snapshot snapshot, List<UUID> later) {
        var byPractice = laterByPractice(workspaceId, later);
        var practices = snapshot.results().stream().collect(Collectors.toMap(ResultFacts::id, ResultFacts::practiceId));
        var edges = snapshot.edges();
        var results = views.bound(
                workspaceId,
                snapshot.results(),
                snapshot.permitted(),
                edges.stream().map(FeedbackBasisRepository.ReadRow::resultId).toList());
        return IntStream.range(0, edges.size())
                .mapToObj(index -> new FeedbackBasisDTO(
                        edges.get(index).resultId(),
                        edges.get(index).problemId(),
                        index,
                        results.get(index),
                        byPractice.get(practices.get(edges.get(index).resultId()))))
                .toList();
    }

    private Map<Long, ReviewBoundResultDTO> laterByPractice(long workspaceId, List<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        var staff = results.readableByStaff(workspaceId, ids);
        var facts = results.facts(workspaceId, ids).stream()
                .filter(result -> staff.contains(result.id()))
                .toList();
        var permitted = evidence.permitsHistory(workspaceId, facts, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var ordered = facts.stream().map(ResultFacts::id).toList();
        var bound = views.bound(workspaceId, facts, permitted, ordered);
        return IntStream.range(0, ordered.size())
                .boxed()
                .collect(Collectors.toMap(index -> facts.get(index).practiceId(), bound::get));
    }
}

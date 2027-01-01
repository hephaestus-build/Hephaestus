package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackBasisDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.check.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.check.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.check.CheckVisibilityPolicy;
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

/** What staff read of the checks behind a piece of feedback. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackBasisRead {
    private final FeedbackBasisRepository basis;
    private final CheckFactsQuery checks;
    private final CheckVisibilityPolicy evidence;
    private final FeedbackViews views;

    /**
     * The bindings of one piece that staff may read. {@code readable} is about every check behind the piece, also
     * those that staff may not read: the text on the work stays hidden while the evidence of any of them is withheld.
     */
    public record Snapshot(
            List<FeedbackBasisRepository.ReadRow> edges,
            List<CheckFacts> checks,
            Set<UUID> permitted,
            boolean readable) {
        public Snapshot {
            edges = List.copyOf(edges);
            checks = List.copyOf(checks);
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
                .map(FeedbackBasisRepository.ReadRow::checkId)
                .distinct()
                .toList();
        var support = ids.isEmpty() ? List.<CheckFacts>of() : checks.facts(workspaceId, ids);
        var permitted = evidence.permitsHistory(workspaceId, support, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var staff = checks.readableByStaff(workspaceId, ids);
        var byCheck = support.stream().collect(Collectors.toMap(CheckFacts::id, Function.identity()));
        var byFeedback = edges.stream().collect(Collectors.groupingBy(FeedbackBasisRepository.ReadRow::feedbackId));
        Map<UUID, Snapshot> snapshots = new LinkedHashMap<>();
        for (var id : feedbackIds) {
            var selected = byFeedback.getOrDefault(id, List.of());
            var checkIds = selected.stream()
                    .map(FeedbackBasisRepository.ReadRow::checkId)
                    .distinct()
                    .toList();
            // Decided on the whole basis, before the checks that staff may not read go.
            boolean readable = !checkIds.isEmpty()
                    && byCheck.keySet().containsAll(checkIds)
                    && permitted.containsAll(checkIds);
            var shown = checkIds.stream().filter(staff::contains).toList();
            snapshots.put(
                    id,
                    new Snapshot(
                            selected.stream()
                                    .filter(edge -> staff.contains(edge.checkId()))
                                    .toList(),
                            shown.stream()
                                    .map(byCheck::get)
                                    .filter(Objects::nonNull)
                                    .toList(),
                            shown.stream().filter(permitted::contains).collect(Collectors.toSet()),
                            readable));
        }
        return snapshots;
    }

    /** The bindings with their checks, in their order. */
    public List<FeedbackBasisDTO> bound(long workspaceId, Snapshot snapshot) {
        var edges = snapshot.edges();
        var checks = views.bound(
                workspaceId,
                snapshot.checks(),
                snapshot.permitted(),
                edges.stream().map(FeedbackBasisRepository.ReadRow::checkId).toList());
        return IntStream.range(0, edges.size())
                .mapToObj(index -> new FeedbackBasisDTO(
                        edges.get(index).checkId(),
                        edges.get(index).problemId(),
                        edges.get(index).ordinal(),
                        checks.get(index)))
                .toList();
    }
}

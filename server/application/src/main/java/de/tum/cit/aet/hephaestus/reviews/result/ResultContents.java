package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.Sighting;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemStates;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** What results hold in the rows beside them, read for many results at once. It checks no reader. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultContents {
    private final SightingRepository sightings;
    private final ProblemRecords problems;
    private final ResultProofMapper proof;
    private final ResultsNow now;
    private final NotReadLines notRead;

    /** What each result says about itself without its words: its severity, and why it no longer holds. */
    record Facts(Map<UUID, Severity> severities, Map<UUID, NoLongerHolds> lapsed) {}

    /** The words beside each result: its quotes, the problems that it saw, and what its capture left out. */
    record Words(
            Map<UUID, ResultProofMapper.Quotes> quotes,
            Map<UUID, List<ProblemHistoryEntry>> problems,
            Map<UUID, String> notRead) {}

    Facts facts(long workspaceId, List<Result> results) {
        return new Facts(
                problems.worstSeen(
                        workspaceId, results.stream().map(Result::getId).toList()),
                now.lapsed(workspaceId, results));
    }

    /** Only for results whose words the reader may read. */
    Words words(long workspaceId, List<Result> permitted) {
        var quotes = proof.quotes(workspaceId, permitted);
        var ids = permitted.stream().map(Result::getId).toList();
        var seen = ids.isEmpty() ? List.<Sighting>of() : sightings.findSeen(workspaceId, ids);
        return new Words(
                quotes,
                seen.stream()
                        .collect(Collectors.groupingBy(
                                Sighting::getResultId,
                                Collectors.mapping(
                                        sighting -> entry(sighting, quotes.get(sighting.getResultId())),
                                        Collectors.toList()))),
                notRead.of(workspaceId, permitted));
    }

    /** The newest result that saw the problem. It says how the problem reads now. */
    Optional<UUID> newestThatSaw(long workspaceId, UUID problemId) {
        return ProblemStates.lastSeen(
                        problems.placed(workspaceId, List.of(problemId)).getOrDefault(problemId, List.of()))
                .map(ProblemStates.Placed::resultId);
    }

    /** A problem as its result saw it, with the place of the first quote that still has its text. */
    private static ProblemHistoryEntry entry(Sighting seen, ResultProofMapper.@Nullable Quotes rests) {
        var citation = rests == null
                ? null
                : rests.ofProblem().getOrDefault(seen.getProblemId(), List.of()).stream()
                        .findFirst()
                        .orElse(null);
        return new ProblemHistoryEntry(
                seen.getProblemId(),
                Objects.requireNonNull(seen.getSeverity()),
                ResultPresentation.statement(seen),
                citation == null ? null : citation.path(),
                citation == null || citation.startLine() == 0 ? null : citation.startLine());
    }
}

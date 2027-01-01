package de.tum.cit.aet.hephaestus.reviews.problem;

import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemState;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/** The problems of a piece of work with their findings, and the state that the findings give. */
@Service
@RequiredArgsConstructor
@NamedInterface(name = "problem", propagate = false)
public class ProblemRecords {
    private final ProblemRepository problems;
    private final FindingRepository findings;

    /** One problem with each finding that counts: none of a result that carries an active Incorrect mark. */
    public record Tracked(Problem problem, List<ProblemStates.Placed> history) {
        public Tracked {
            history = List.copyOf(history);
        }

        public Optional<ProblemState> state() {
            return ProblemStates.of(history);
        }
    }

    /** The problems of one item, practice and subject, in a stable order. */
    public List<Tracked> ofSubject(long workspaceId, long itemId, long practiceId, About about) {
        var found = problems.findOfSubject(workspaceId, itemId, practiceId, about.accountId(), about.role());
        var placed = placed(workspaceId, found.stream().map(Problem::getId).toList());
        return found.stream()
                .map(problem -> new Tracked(problem, placed.getOrDefault(problem.getId(), List.of())))
                .toList();
    }

    /** The findings of each problem that has one. */
    public Map<UUID, List<ProblemStates.Placed>> placed(long workspaceId, Collection<UUID> problemIds) {
        if (problemIds.isEmpty()) return Map.of();
        return findings.findPlaced(workspaceId, problemIds).stream()
                .collect(Collectors.groupingBy(
                        FindingRepository.Placed::getProblemId,
                        Collectors.mapping(ProblemStates.Placed::of, Collectors.toList())));
    }

    /** The severity of each result that saw a problem: that of the worst one. Nothing stores it. */
    public Map<UUID, Severity> worstSeen(long workspaceId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return Map.of();
        return findings.findSeen(workspaceId, resultIds).stream()
                .filter(finding -> finding.getSeverity() != null)
                .collect(Collectors.toMap(
                        Finding::getResultId,
                        Finding::getSeverity,
                        (left, right) -> left.rank() <= right.rank() ? left : right));
    }

    /** The state of each problem that has a finding. */
    public Map<UUID, ProblemState> states(long workspaceId, Collection<UUID> problemIds) {
        return placed(workspaceId, problemIds).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        entry -> ProblemStates.of(entry.getValue()).orElseThrow()));
    }
}

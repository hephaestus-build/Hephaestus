package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemStates;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.ProblemHistoryEntry;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** What checks hold in the rows beside them, read for many checks at once. It checks no reader. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CheckContents {
    private final FindingRepository findings;
    private final ProblemRecords problems;
    private final CheckProofMapper proof;
    private final ChecksNow now;
    private final NotReadLines notRead;

    /** What each check says about itself without its words: its severity, and why it no longer holds. */
    record Facts(Map<UUID, Severity> severities, Map<UUID, NoLongerHolds> lapsed) {}

    /** The words beside each check: its quotes, the problems that it saw, and what its capture left out. */
    record Words(
            Map<UUID, CheckProofMapper.Quotes> quotes,
            Map<UUID, List<ProblemHistoryEntry>> problems,
            Map<UUID, String> notRead) {}

    Facts facts(long workspaceId, List<ReviewCheck> checks) {
        return new Facts(
                problems.worstSeen(
                        workspaceId, checks.stream().map(ReviewCheck::getId).toList()),
                now.lapsed(workspaceId, checks));
    }

    /** Only for checks whose words the reader may read. */
    Words words(long workspaceId, List<ReviewCheck> permitted) {
        var quotes = proof.quotes(workspaceId, permitted);
        var ids = permitted.stream().map(ReviewCheck::getId).toList();
        var seen = ids.isEmpty() ? List.<Finding>of() : findings.findSeen(workspaceId, ids);
        return new Words(
                quotes,
                seen.stream()
                        .collect(Collectors.groupingBy(
                                Finding::getCheckId,
                                Collectors.mapping(
                                        finding -> entry(finding, quotes.get(finding.getCheckId())),
                                        Collectors.toList()))),
                notRead.of(workspaceId, permitted));
    }

    /** The newest check that saw the problem. It says how the problem reads now. */
    Optional<UUID> newestThatSaw(long workspaceId, UUID problemId) {
        return ProblemStates.lastSeen(
                        problems.placed(workspaceId, List.of(problemId)).getOrDefault(problemId, List.of()))
                .map(ProblemStates.Placed::checkId);
    }

    /** A problem as its check saw it, with the place of the first quote that still has its text. */
    private static ProblemHistoryEntry entry(Finding seen, CheckProofMapper.@Nullable Quotes rests) {
        var citation = rests == null
                ? null
                : rests.ofProblem().getOrDefault(seen.requireProblemId(), List.of()).stream()
                        .findFirst()
                        .orElse(null);
        return new ProblemHistoryEntry(
                seen.requireProblemId(),
                seen.getId(),
                Objects.requireNonNull(seen.getSeverity()),
                CheckPresentation.statement(seen),
                citation == null ? null : citation.path(),
                citation == null || citation.startLine() == 0 ? null : citation.startLine());
    }
}

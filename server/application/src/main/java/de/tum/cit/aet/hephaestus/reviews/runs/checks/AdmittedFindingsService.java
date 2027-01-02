package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.evidence.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.contract.AdmittedFindings;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding.ForProblem;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPracticeRepository;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class AdmittedFindingsService implements AdmittedFindings {
    private final CheckRepository checks;
    private final FindingRepository findings;
    private final EvidenceRepository evidence;
    private final ReviewPracticeRepository practices;

    @Override
    @Transactional(readOnly = true)
    public Findings of(long workspaceId, UUID checkId) {
        var check = checks.findByIdAndWorkspaceId(checkId, workspaceId).orElseThrow();
        boolean automatic = practices.findSealedFeedbackModes(workspaceId, List.of(check.getReviewId())).stream()
                .anyMatch(recorded ->
                        recorded.practiceId() == check.getPracticeId() && recorded.mode() == FeedbackMode.AUTOMATIC);
        var quotes = evidence.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(workspaceId, List.of(checkId));
        return new Findings(
                check.getRevision(),
                automatic,
                findings.findSeen(workspaceId, List.of(checkId)).stream()
                        .map(seen -> new Finding(
                                seen.requireProblemId(),
                                seen.getStatement(),
                                quotes.stream()
                                        .filter(quote -> seen.requireProblemId().equals(quote.getProblemId())
                                                && namesLines(quote, check.getItemId()))
                                        .map(quote -> new Lines(
                                                quote.getSource(),
                                                Objects.requireNonNull(quote.getPath()),
                                                Objects.requireNonNull(quote.getFrom()),
                                                quote.getTo()))
                                        .toList()))
                        .toList());
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Said> newest(long workspaceId, Collection<UUID> problemIds) {
        if (problemIds.isEmpty()) return Map.of();
        var order = Comparator.comparing(FindingRepository.Placed::getOrderedAt)
                .thenComparing(FindingRepository.Placed::getRecordedAt)
                .thenComparing(placed -> placed.getReviewId().toString());
        Map<UUID, FindingRepository.Placed> placed = findings.findPlaced(workspaceId, problemIds).stream()
                .collect(Collectors.toMap(
                        FindingRepository.Placed::getProblemId, Function.identity(), BinaryOperator.maxBy(order)));
        var ids = placed.values().stream()
                .map(FindingRepository.Placed::getCheckId)
                .distinct()
                .toList();
        if (ids.isEmpty()) return Map.of();
        Map<UUID, ReviewCheck> rows = checks.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .collect(Collectors.toMap(ReviewCheck::getId, Function.identity()));
        var words = findings.findSeen(workspaceId, ids).stream()
                .collect(Collectors.toMap(
                        row -> new ForProblem(row.getCheckId(), row.requireProblemId()), Function.identity()));
        var quotes = evidence.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(workspaceId, ids);
        Map<UUID, Said> answer = new HashMap<>();
        placed.forEach((problem, newest) -> {
            var check = rows.get(newest.getCheckId());
            var finding = words.get(new ForProblem(newest.getCheckId(), problem));
            if (check == null || (newest.getSeen() && finding == null)) return;
            answer.put(
                    problem,
                    new Said(
                            check.getId(),
                            finding == null ? null : finding.getId(),
                            check.getReviewId(),
                            newest.getOrderedAt(),
                            check.getPracticeId(),
                            check.getAboutAccountId(),
                            check.getAboutRole(),
                            newest.getSeen(),
                            finding == null || finding.getSeverity() == null
                                    ? null
                                    : finding.getSeverity().name(),
                            finding == null ? null : finding.getStatement(),
                            finding == null ? null : finding.getExplanation(),
                            finding == null ? null : finding.getNextStep(),
                            quotes.stream()
                                    .filter(quote -> check.getId().equals(quote.getCheckId())
                                            && problem.equals(quote.getProblemId())
                                            && Objects.equals(quote.getItemId(), check.getItemId())
                                            && quote.getQuote() != null)
                                    .map(quote -> new Quote(
                                            quote.getPath(),
                                            // Line 0 says that the quote has no line in the file.
                                            Objects.equals(quote.getFrom(), 0) ? null : quote.getFrom(),
                                            CredentialForm.withoutValues(Objects.requireNonNull(quote.getQuote()))))
                                    .toList()));
        });
        return Map.copyOf(answer);
    }

    /** A quote can come from another item, and a line of the old side is not in the file any more. */
    private static boolean namesLines(Evidence quote, long itemId) {
        return quote.getPath() != null
                && quote.getFrom() != null
                && Objects.equals(quote.getItemId(), itemId)
                && !CitationSide.OLD.name().equals(quote.getSide());
    }
}

package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings;
import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import de.tum.cit.aet.hephaestus.reviews.model.Finding.ForProblem;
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
    private final ResultRepository results;
    private final FindingRepository findings;
    private final EvidenceRepository evidence;
    private final ReviewPracticeRepository practices;

    @Override
    @Transactional(readOnly = true)
    public Findings of(long workspaceId, UUID resultId) {
        var result = results.findByIdAndWorkspaceId(resultId, workspaceId).orElseThrow();
        boolean automatic = practices.findSealedFeedbackModes(workspaceId, List.of(result.getReviewId())).stream()
                .anyMatch(recorded ->
                        recorded.practiceId() == result.getPracticeId() && recorded.mode() == FeedbackMode.AUTOMATIC);
        var quotes =
                evidence.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(workspaceId, List.of(resultId));
        return new Findings(
                result.getRevision(),
                automatic,
                findings.findSeen(workspaceId, List.of(resultId)).stream()
                        .map(seen -> new Finding(
                                seen.requireProblemId(),
                                seen.getStatement(),
                                quotes.stream()
                                        .filter(quote -> seen.requireProblemId().equals(quote.getProblemId())
                                                && namesLines(quote, result.getItemId()))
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
                .map(FindingRepository.Placed::getResultId)
                .distinct()
                .toList();
        if (ids.isEmpty()) return Map.of();
        Map<UUID, Result> rows = results.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .collect(Collectors.toMap(Result::getId, Function.identity()));
        var words = findings.findSeen(workspaceId, ids).stream()
                .collect(Collectors.toMap(
                        row -> new ForProblem(row.getResultId(), row.requireProblemId()), Function.identity()));
        var quotes = evidence.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(workspaceId, ids);
        Map<UUID, Said> answer = new HashMap<>();
        placed.forEach((problem, newest) -> {
            var result = rows.get(newest.getResultId());
            var finding = words.get(new ForProblem(newest.getResultId(), problem));
            if (result == null || (newest.getSeen() && finding == null)) return;
            answer.put(
                    problem,
                    new Said(
                            result.getId(),
                            result.getReviewId(),
                            newest.getOrderedAt(),
                            result.getPracticeId(),
                            result.getAboutAccountId(),
                            result.getAboutRole(),
                            result.isMigratedHistory(),
                            newest.getSeen(),
                            finding == null || finding.getSeverity() == null
                                    ? null
                                    : finding.getSeverity().name(),
                            finding == null ? null : finding.getStatement(),
                            finding == null ? null : finding.getExplanation(),
                            finding == null ? null : finding.getNextStep(),
                            quotes.stream()
                                    .filter(quote -> result.getId().equals(quote.getResultId())
                                            && problem.equals(quote.getProblemId())
                                            && Objects.equals(quote.getItemId(), result.getItemId())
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

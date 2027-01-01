package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultFollowUpDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultFollowUps {
    private final FindingRepository findings;
    private final ResultFactsQuery results;
    private final ResultVisibilityPolicy visibility;
    private final Evidence evidence;

    record Read(@Nullable String reviewedHead, List<ResultFollowUpDTO> followUps) {
        static final Read EMPTY = new Read(null, List.of());
    }

    /**
     * What the next result said about each problem of the earlier one. The caller admitted the earlier result. Each
     * later result still needs its own evidence check.
     */
    Read read(Result prior, ResultView view) {
        var review = view.review();
        var version = prior.getRevision();
        var reader = prior.getAboutAccountId();
        var kind = prior.getItemKind();
        if (reader == null
                || !prior.isAdmissibleProof()
                || view.version() == null
                || version == null
                || version.isBlank()
                || version.length() > 1024
                || review.getKind() != ReviewKind.ITEM
                || review.getItemId() != prior.getItemId()
                || !version.equals(review.getItemVersion())
                || !kind.equals(review.getItemKind())
                || !kind.equals(view.item().kind())
                || view.item().removedAt() != null
                || !(view.item().reference() instanceof ProviderReference.Visible source)
                || !"AVAILABLE".equals(source.availability())) return Read.EMPTY;
        var head = evidence.reviewedHead(kind, version, review.getBaseVersion());
        long ws = prior.getWorkspaceId();
        var links = findings.findFollowUps(ws, prior.getId());
        if (links.isEmpty()) return new Read(head, List.of());
        var linked =
                results
                        .facts(
                                ws,
                                links.stream()
                                        .map(FindingRepository.FollowUp::getResultId)
                                        .distinct()
                                        .toList())
                        .stream()
                        .filter(ResultFacts::isAdmissibleProof)
                        .collect(Collectors.toMap(ResultFacts::id, Function.identity()));
        var admitted = visibility.permitsShown(ws, linked.values(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var words =
                findings
                        .findSeen(
                                ws,
                                Stream.concat(Stream.of(prior.getId()), linked.keySet().stream())
                                        .toList())
                        .stream()
                        .collect(Collectors.toMap(
                                finding -> new Finding.ForProblem(finding.getResultId(), finding.requireProblemId()),
                                Function.identity()));
        var followUps = new ArrayList<ResultFollowUpDTO>();
        for (var link : links) {
            var next = linked.get(link.getResultId());
            if (next == null || !admitted.contains(next.id())) continue;
            var pinned = next.revision();
            if (pinned == null || pinned.isBlank() || pinned.length() > 1024) continue;
            var before = words.get(new Finding.ForProblem(prior.getId(), link.getProblemId()));
            var after = words.get(new Finding.ForProblem(next.id(), link.getProblemId()));
            followUps.add(new ResultFollowUpDTO(
                    link.getProblemId(),
                    next.id(),
                    link.getSeen() ? link.getProblemId() : null,
                    !link.getSeen()
                            ? ProblemBaselineState.ABSENT
                            : before != null && after != null && sameWords(before, after)
                                    ? ProblemBaselineState.UNCHANGED
                                    : ProblemBaselineState.UPDATED,
                    pinned,
                    evidence.reviewedHead(kind, pinned, link.getBaseVersion()),
                    next.recordedAt()));
        }
        return new Read(head, followUps);
    }

    /** Whether two results say the same about a problem that both saw, whatever lines their quotes are on. */
    private static boolean sameWords(Finding before, Finding after) {
        return before.getSeverity() == after.getSeverity()
                && Objects.equals(before.getStatement(), after.getStatement())
                && Objects.equals(before.getExplanation(), after.getExplanation())
                && Objects.equals(before.getNextStep(), after.getNextStep())
                && Objects.equals(before.getBasis(), after.getBasis());
    }
}

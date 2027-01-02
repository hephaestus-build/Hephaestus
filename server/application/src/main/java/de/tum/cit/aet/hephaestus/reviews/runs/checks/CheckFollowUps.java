package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckFollowUpDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CheckFollowUps {
    private final FindingRepository findings;
    private final CheckFactsQuery checks;
    private final CheckVisibilityPolicy visibility;
    private final Evidence evidence;

    record Read(@Nullable String reviewedHead, List<CheckFollowUpDTO> followUps) {
        static final Read EMPTY = new Read(null, List.of());
    }

    /**
     * What the next check said about each problem of the earlier one. The caller admitted the earlier check. Each
     * later check still needs its own evidence check.
     */
    Read read(ReviewCheck prior, CheckView view) {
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
                checks
                        .facts(
                                ws,
                                links.stream()
                                        .map(FindingRepository.FollowUp::getCheckId)
                                        .distinct()
                                        .toList())
                        .stream()
                        .filter(CheckFacts::isAdmissibleProof)
                        .collect(Collectors.toMap(CheckFacts::id, Function.identity()));
        var admitted = visibility.permitsShown(ws, linked.values(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var words =
                findings
                        .findSeen(
                                ws,
                                Stream.concat(Stream.of(prior.getId()), linked.keySet().stream())
                                        .toList())
                        .stream()
                        .collect(Collectors.toMap(
                                finding -> new Finding.ForProblem(finding.getCheckId(), finding.requireProblemId()),
                                Function.identity()));
        return new Read(head, followUps(prior.getId(), kind, evidence, links, linked, admitted, words));
    }

    static List<CheckFollowUpDTO> followUps(
            UUID prior,
            String kind,
            Evidence evidence,
            List<FindingRepository.FollowUp> links,
            Map<UUID, CheckFacts> linked,
            Set<UUID> admitted,
            Map<Finding.ForProblem, Finding> words) {
        var followUps = new ArrayList<CheckFollowUpDTO>();
        for (var link : links) {
            var next = linked.get(link.getCheckId());
            if (next == null || !admitted.contains(next.id())) continue;
            var pinned = next.revision();
            if (pinned == null || pinned.isBlank() || pinned.length() > 1024) continue;
            var before = words.get(new Finding.ForProblem(prior, link.getProblemId()));
            var after = words.get(new Finding.ForProblem(next.id(), link.getProblemId()));
            followUps.add(new CheckFollowUpDTO(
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
        return List.copyOf(followUps);
    }

    /** Whether two checks say the same about a problem that both saw, whatever lines their quotes are on. */
    private static boolean sameWords(Finding before, Finding after) {
        return before.getSeverity() == after.getSeverity()
                && Objects.equals(before.getStatement(), after.getStatement())
                && Objects.equals(before.getExplanation(), after.getExplanation())
                && Objects.equals(before.getNextStep(), after.getNextStep())
                && Objects.equals(before.getBasis(), after.getBasis());
    }
}

package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultFollowUpDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultFollowUps {
    private final ProblemLineageRepository lineage;
    private final ResultFactsQuery results;
    private final ResultVisibilityPolicy visibility;
    private final Evidence evidence;

    record Read(@Nullable String reviewedHead, List<ResultFollowUpDTO> followUps) {
        static final Read EMPTY = new Read(null, List.of());
    }

    /** The caller admitted the earlier result. Each linked result still needs its own evidence check. */
    Read read(Result prior, ResultView view) {
        var review = view.review();
        var version = prior.getItemVersion();
        var reader = prior.getDeveloperId();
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
        var links = lineage.followUps(ws, prior.getId(), prior.getItemId(), kind, prior.getPracticeId(), reader);
        if (links.isEmpty()) return new Read(head, List.of());
        var linked = results
                .facts(
                        ws,
                        links.stream()
                                .map(ProblemLineageRepository.FollowUp::getResultId)
                                .distinct()
                                .toList())
                .stream()
                .filter(ResultFacts::isAdmissibleProof)
                .collect(Collectors.toMap(ResultFacts::id, Function.identity()));
        var admitted = visibility.permitsShown(ws, linked.values(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var followUps = new ArrayList<ResultFollowUpDTO>();
        for (var link : links) {
            var next = linked.get(link.getResultId());
            if (next == null || !admitted.contains(next.id())) continue;
            var pinned = next.itemVersion();
            if (pinned == null || pinned.isBlank() || pinned.length() > 1024) continue;
            followUps.add(new ResultFollowUpDTO(
                    link.getPriorProblemId(),
                    next.id(),
                    link.getProblemId(),
                    link.getComparison(),
                    pinned,
                    evidence.reviewedHead(kind, pinned, link.getBaseVersion()),
                    next.recordedAt()));
        }
        return new Read(head, followUps);
    }
}

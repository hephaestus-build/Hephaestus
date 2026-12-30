package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings;
import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class AdmittedFindingsService implements AdmittedFindings {
    private final ResultRepository results;
    private final SightingRepository sightings;
    private final EvidenceRepository evidence;
    private final ReviewPracticeRepository practices;

    @Override
    @Transactional(readOnly = true)
    public Findings of(long workspaceId, UUID resultId) {
        var result = results.findByIdAndWorkspaceId(resultId, workspaceId).orElseThrow();
        boolean automatic = practices.findSealedFeedbackModes(workspaceId, List.of(result.getReviewId())).stream()
                .filter(recorded -> recorded.practiceId() == result.getPracticeId())
                .findFirst()
                .filter(recorded -> recorded.mode() == FeedbackMode.AUTOMATIC)
                .isPresent();
        var quotes =
                evidence.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(workspaceId, List.of(resultId));
        return new Findings(
                result.getRevision(),
                automatic,
                sightings.findSeen(workspaceId, List.of(resultId)).stream()
                        .map(seen -> new Finding(
                                seen.getProblemId(),
                                seen.getStatement(),
                                quotes.stream()
                                        .filter(quote -> seen.getProblemId().equals(quote.getProblemId())
                                                && inTheChange(quote, result.getItemId()))
                                        .map(quote -> new Lines(
                                                Objects.requireNonNull(quote.getPath()),
                                                Objects.requireNonNull(quote.getFrom()),
                                                quote.getTo()))
                                        .toList()))
                        .toList());
    }

    /**
     * A quote can come from another item, and a line of the old side is not in the file any more. Only a quote of a
     * change has a side ({@code CitationCapabilities}).
     */
    private static boolean inTheChange(Evidence quote, long itemId) {
        return quote.getPath() != null
                && quote.getFrom() != null
                && Objects.equals(quote.getItemId(), itemId)
                && CitationSide.NEW.name().equals(quote.getSide());
    }
}

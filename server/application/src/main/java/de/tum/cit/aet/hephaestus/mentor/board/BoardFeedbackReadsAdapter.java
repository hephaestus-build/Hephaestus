package de.tum.cit.aet.hephaestus.mentor.board;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.feedback.OpenBoardFeedback;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackReads;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
class BoardFeedbackReadsAdapter implements BoardFeedbackReads {
    private final OwnerScope owners;
    private final BoardFeedbackRepository feedback;
    private final OpenBoardFeedback open;
    private final SubmittedVersions submitted;

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, OfReview> ofReviews(long workspaceId, long boardId, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return Map.of();
        owners.ofWorkspaceJob(workspaceId);
        var found = new HashMap<UUID, OfReview>();
        // Asked before the texts: feedback that is written in between then shows as written, never as neither.
        open.among(workspaceId, reviewIds).forEach(review -> found.put(review, new OfReview(true, null)));
        var rows = feedback.findOfReviews(workspaceId, boardId, reviewIds);
        if (rows.isEmpty()) return found;
        var results = feedback
                .findSources(
                        workspaceId, rows.stream().map(BoardFeedback::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(BoardFeedbackRepository.Rested::feedbackId));
        var versions = results.values().stream()
                .flatMap(List::stream)
                .map(BoardFeedbackRepository.Rested::versionId)
                .filter(Objects::nonNull)
                .map(version -> new SubmittedVersions.Ref(boardId, version))
                .collect(Collectors.toSet());
        var states = submitted.states(workspaceId, versions);
        for (var row : rows) {
            var rested = results.getOrDefault(row.getId(), List.of());
            if (rested.isEmpty()
                    || rested.stream()
                            .map(BoardFeedbackRepository.Rested::versionId)
                            .filter(Objects::nonNull)
                            .anyMatch(version -> states.get(new SubmittedVersions.Ref(boardId, version))
                                    != SubmittedVersions.State.AVAILABLE)) continue;
            found.put(
                    row.getReviewId(),
                    new OfReview(
                            false,
                            new Written(
                                    row.getId(),
                                    row.getBody(),
                                    row.getCreatedAt(),
                                    rested.stream()
                                            .filter(BoardFeedbackRepository.Rested::cited)
                                            .map(BoardFeedbackRepository.Rested::resultId)
                                            .filter(Objects::nonNull)
                                            .toList(),
                                    rested.stream()
                                            .map(BoardFeedbackRepository.Rested::resultId)
                                            .filter(Objects::nonNull)
                                            .toList())));
        }
        return found;
    }
}

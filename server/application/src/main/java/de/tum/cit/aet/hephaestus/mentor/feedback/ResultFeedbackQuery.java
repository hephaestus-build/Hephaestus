package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackCopyRefDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFeedback;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Answers the {@link ResultFeedback} of Reviews from the mentor's feedback. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultFeedbackQuery implements ResultFeedback {
    private final ResultFeedbackRepository feedback;
    private final FeedbackVisibilityService visibility;

    @Override
    public Map<UUID, List<OwnFeedbackRefDTO>> own(long workspaceId, long developerId, Collection<UUID> resultIds) {
        Map<UUID, List<OwnFeedbackRefDTO>> byResult = new HashMap<>();
        var rows = feedback.ownFeedback(workspaceId, developerId, resultIds).stream()
                .filter(row -> FeedbackState.VISIBLE_TO_DEVELOPER.contains(row.getState()))
                .toList();
        if (rows.isEmpty()) return byResult;
        var feedbackIds = rows.stream()
                .map(ResultFeedbackRepository.OwnFeedback::getId)
                .distinct()
                .toList();
        var withdrawn = visibility.withdrawnAt(workspaceId, feedbackIds);
        var copies = feedback.ownCopies(workspaceId, feedbackIds).stream()
                .collect(Collectors.groupingBy(
                        ResultFeedbackRepository.OwnCopy::getFeedbackId,
                        Collectors.mapping(
                                row -> new OwnFeedbackCopyRefDTO(
                                        row.getId(), row.getKind(), row.getExternalUrl(), row.getPostedAt()),
                                Collectors.toList())));
        rows.stream().filter(row -> !withdrawn.containsKey(row.getId())).forEach(row -> {
            var responded = row.getRespondedAt();
            var response = responded == null
                    ? null
                    : new FeedbackResponseDTO(
                            row.getResolution(),
                            row.getUsefulness(),
                            row.getResolution() == null ? null : row.getComment(),
                            responded,
                            row.getAnswerId(),
                            row.getAnsweredAt(),
                            row.getRatedAt(),
                            row.getRatingNote());
            byResult.computeIfAbsent(row.getResultId(), ignored -> new ArrayList<>())
                    .add(new OwnFeedbackRefDTO(
                            row.getId(),
                            row.getDestination(),
                            row.getState(),
                            row.getDeliveredAt(),
                            response,
                            copies.getOrDefault(row.getId(), List.of())));
        });
        return byResult;
    }
}

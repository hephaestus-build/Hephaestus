package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.core.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.response.FeedbackResponses;
import de.tum.cit.aet.hephaestus.reviews.practices.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
@Transactional
public class FeedbackResponseService {

    private final FeedbackResponseRepository responses;
    private final FeedbackRepository feedbackRepository;
    private final FeedbackVisibilityService visibility;
    private final CurrentDeveloperLookup currentDeveloperLookup;
    private final PersonDataWriteFence privacy;
    private final PracticeTrustMeters trust;

    public FeedbackResponseDTO replaceResponse(
            WorkspaceContext workspace, UUID feedbackId, FeedbackResponseRequestDTO request) {
        return respond(
                workspace.id(),
                feedbackId,
                currentDeveloperLookup.currentDeveloperIdElseThrow(),
                request.resolution(),
                request.usefulness(),
                request.comment());
    }

    public FeedbackResponseDTO respond(
            long workspaceId,
            UUID feedbackId,
            long developerId,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment) {
        validate(resolution, usefulness, comment);
        requireWritable(developerId);
        requireShown(workspaceId, feedbackId, developerId, true);
        if (visibility.withdrawn(workspaceId, feedbackId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This feedback was withdrawn.");
        }
        var current = responses.findCurrent(workspaceId, feedbackId);
        if (current.filter(row -> row.getResolution() == resolution
                        && row.getUsefulness() == usefulness
                        && Objects.equals(row.getComment(), comment))
                .isPresent()) {
            return FeedbackResponses.dto(current.get());
        }
        // A new comment or usefulness on the same resolution is no new answer.
        if (resolution != null && current.map(FeedbackResponse::getResolution).orElse(null) != resolution) {
            TransactionCallbacks.afterCommit(() -> trust.responded(resolution));
        }
        return append(workspaceId, feedbackId, resolution, usefulness, comment);
    }

    public FeedbackResponseDTO deleteResponse(WorkspaceContext workspace, UUID feedbackId) {
        long developerId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        requireWritable(developerId);
        requireShown(workspace.id(), feedbackId, developerId, true);
        var current = responses.findCurrent(workspace.id(), feedbackId);
        if (current.filter(
                        row -> row.getResolution() == null && row.getUsefulness() == null && row.getComment() == null)
                .isPresent()) {
            return FeedbackResponses.dto(current.get());
        }
        return append(workspace.id(), feedbackId, null, null, null);
    }

    @Transactional(readOnly = true)
    public FeedbackResponseDTO getResponse(WorkspaceContext workspace, UUID feedbackId) {
        requireShown(workspace.id(), feedbackId, currentDeveloperLookup.currentDeveloperIdElseThrow(), false);
        return responses
                .findCurrent(workspace.id(), feedbackId)
                .map(FeedbackResponses::dto)
                .orElseGet(FeedbackResponseDTO::empty);
    }

    private FeedbackResponseDTO append(
            long workspaceId,
            UUID feedbackId,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment) {
        var id = UUID.randomUUID();
        responses.append(
                id,
                workspaceId,
                feedbackId,
                resolution == null ? null : resolution.name(),
                usefulness == null ? null : usefulness.name(),
                comment);
        return FeedbackResponses.dto(
                responses.findByIdAndWorkspaceId(id, workspaceId).orElseThrow());
    }

    /** A team review's feedback reads as unknown, as in every reader that exists today (ADR 0167 decision 3). */
    private Feedback requireShown(long workspaceId, UUID feedbackId, long developerId, boolean lock) {
        if (feedbackRepository.findShown(feedbackId, workspaceId).isEmpty())
            throw new EntityNotFoundException("Feedback", feedbackId.toString());
        Feedback feedback = (lock
                        ? feedbackRepository.lockByIdAndWorkspaceId(feedbackId, workspaceId)
                        : feedbackRepository.findByIdAndWorkspaceId(feedbackId, workspaceId))
                .filter(row -> row.getDeveloperId() == developerId && row.getDeliveredAt() != null)
                .orElseThrow(() -> new EntityNotFoundException("Feedback", feedbackId.toString()));
        return feedback;
    }

    private void requireWritable(long developerId) {
        if (!privacy.holdForAccountWrite(developerId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Your account cannot change feedback responses.");
        }
    }

    private static void validate(
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment) {
        if (resolution == null && usefulness == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a resolution or a usefulness rating.");
        }
        if (comment != null && comment.length() > 2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep your comment within 2,000 characters.");
        }
    }
}

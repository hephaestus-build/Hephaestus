package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponses;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.MentoringProblems;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class FeedbackResponseService {

    private final FeedbackResponseRepository responses;
    private final FeedbackRepository feedbackRepository;
    private final FeedbackVisibilityService visibility;
    private final CurrentDeveloperLookup currentDeveloperLookup;
    private final Removals removals;
    private final PracticeTrustMeters trust;
    private final CommentRemoval removal;

    public FeedbackResponseDTO replaceResponse(
            WorkspaceContext workspace, UUID feedbackId, FeedbackResponseRequestDTO request) {
        long developerId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        if (!Boolean.TRUE.equals(request.removeComment()))
            return respond(workspace.id(), feedbackId, developerId, request);
        if (request.resolution() != FeedbackResolution.DISAGREE)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Hephaestus removes its comment only when you disagree.");
        requireWritable(developerId);
        requireShown(workspace.id(), feedbackId, developerId, false);
        removal.lock(workspace.id(), feedbackId, developerId);
        var response = respond(workspace.id(), feedbackId, developerId, request);
        removal.ask(workspace.id(), feedbackId, developerId);
        return response;
    }

    /** For an answer that no page took: one that begins here stays closed to admins. */
    public FeedbackResponseDTO respond(
            long workspaceId,
            UUID feedbackId,
            long developerId,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment) {
        return respond(
                workspaceId,
                feedbackId,
                developerId,
                new FeedbackResponseRequestDTO(usefulness, resolution, comment, null, null, null));
    }

    public FeedbackResponseDTO respond(
            long workspaceId, UUID feedbackId, long developerId, FeedbackResponseRequestDTO request) {
        var resolution = request.resolution();
        var usefulness = request.usefulness();
        var comment = request.comment();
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
        var replaced = current.filter(row -> !isCleared(row));
        // A page from before the mark sends neither, so it names no answer. Its own answer is closed to admins below.
        if (request.adminsMayRead() != null
                && !Objects.equals(replaced.map(FeedbackResponse::getId).orElse(null), request.replacesId())) {
            throw new ErrorResponseException(HttpStatus.CONFLICT, MentoringProblems.changedSinceShown("answer"), null);
        }
        // A new comment or usefulness on the same resolution is no new answer.
        if (resolution != null && current.map(FeedbackResponse::getResolution).orElse(null) != resolution) {
            TransactionCallbacks.afterCommit(() -> trust.responded(resolution));
        }
        // Admins read only what the page said that they read, and a change of an answer that was closed opens nothing.
        boolean adminsMayRead = Boolean.TRUE.equals(request.adminsMayRead())
                && replaced.map(FeedbackResponse::isAdminsMayRead).orElse(true);
        return append(workspaceId, feedbackId, resolution, usefulness, comment, adminsMayRead);
    }

    public FeedbackResponseDTO deleteResponse(WorkspaceContext workspace, UUID feedbackId) {
        long developerId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        requireWritable(developerId);
        requireShown(workspace.id(), feedbackId, developerId, true);
        var current = responses.findCurrent(workspace.id(), feedbackId);
        if (current.filter(FeedbackResponseService::isCleared).isPresent()) {
            return FeedbackResponses.dto(current.get());
        }
        return append(workspace.id(), feedbackId, null, null, null, false);
    }

    @Transactional(readOnly = true)
    public FeedbackResponseDTO getResponse(WorkspaceContext workspace, UUID feedbackId) {
        requireShown(workspace.id(), feedbackId, currentDeveloperLookup.currentDeveloperIdElseThrow(), false);
        return responses
                .findCurrent(workspace.id(), feedbackId)
                .map(FeedbackResponses::dto)
                .orElseGet(FeedbackResponseDTO::empty);
    }

    private static boolean isCleared(FeedbackResponse row) {
        return row.getResolution() == null && row.getUsefulness() == null && row.getComment() == null;
    }

    private FeedbackResponseDTO append(
            long workspaceId,
            UUID feedbackId,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment,
            boolean adminsMayRead) {
        var id = UUID.randomUUID();
        responses.append(
                id,
                workspaceId,
                feedbackId,
                resolution == null ? null : resolution.name(),
                usefulness == null ? null : usefulness.name(),
                comment,
                adminsMayRead);
        return FeedbackResponses.dto(
                responses.findByIdAndWorkspaceId(id, workspaceId).orElseThrow());
    }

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
        if (!removals.holdForAccount(developerId, Removals.AccountWrite.CONTENT)) {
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

package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponses;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MentoringProblems;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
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
    private final DeliveredFeedback delivered;
    private final CurrentDeveloperLookup currentDeveloperLookup;
    private final Removals removals;
    private final FeedbackResponseMeters trust;

    public FeedbackResponseDTO replaceResponse(
            WorkspaceContext workspace, UUID feedbackId, FeedbackResponseRequestDTO request) {
        long developerId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        if (Boolean.TRUE.equals(request.removeComment()) && request.resolution() != FeedbackResolution.DISAGREE)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Hephaestus removes its comment only when you disagree.");
        return respond(workspace.id(), feedbackId, developerId, request);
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
        var card = requireShown(workspaceId, feedbackId, developerId, true);
        if (Boolean.TRUE.equals(request.removeComment())) delivered.withdraw(workspaceId, card);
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

    private DeliveredFeedback.Card requireShown(long workspaceId, UUID feedbackId, long developerId, boolean lock) {
        var card = delivered.read(workspaceId, developerId).stream()
                .filter(shown -> shown.id().equals(feedbackId))
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Feedback", feedbackId.toString()));
        if (lock) delivered.hold(workspaceId, developerId, card);
        return card;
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

package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponses;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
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
            return respond(
                    workspace.id(),
                    feedbackId,
                    developerId,
                    request.resolution(),
                    request.usefulness(),
                    request.comment());
        if (request.resolution() != FeedbackResolution.DISAGREE)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Hephaestus removes its comment only when you disagree.");
        requireWritable(developerId);
        requireShown(workspace.id(), feedbackId, developerId, false);
        removal.lock(workspace.id(), feedbackId, developerId);
        var response = respond(
                workspace.id(), feedbackId, developerId, request.resolution(), request.usefulness(), request.comment());
        removal.ask(workspace.id(), feedbackId, developerId);
        return response;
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

    public FeedbackResponseDTO answer(
            WorkspaceContext workspace, UUID feedbackId, FeedbackResolution resolution, @Nullable String note) {
        long developerId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        var current = lockResponse(workspace.id(), feedbackId, developerId);
        if (current.getResolution() == resolution && Objects.equals(current.answerNote(), note)) {
            return FeedbackResponses.dto(current);
        }
        if (current.getResolution() != resolution) {
            TransactionCallbacks.afterCommit(() -> trust.responded(resolution));
        }
        var id = UUID.randomUUID();
        responses.appendActs(
                id,
                workspace.id(),
                feedbackId,
                resolution.name(),
                name(current.getUsefulness()),
                note,
                id,
                null,
                true,
                current.getRatedAt(),
                false,
                current.ratingNote());
        return stored(workspace.id(), id);
    }

    public FeedbackResponseDTO undo(WorkspaceContext workspace, UUID feedbackId, UUID answerId) {
        long developerId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        var current = lockResponse(workspace.id(), feedbackId, developerId);
        if (!answerId.equals(current.getAnswerId())) {
            return FeedbackResponses.dto(current);
        }
        var id = UUID.randomUUID();
        responses.appendActs(
                id,
                workspace.id(),
                feedbackId,
                null,
                name(current.getUsefulness()),
                null,
                null,
                null,
                false,
                current.getRatedAt(),
                false,
                current.ratingNote());
        return stored(workspace.id(), id);
    }

    public FeedbackResponseDTO rate(
            WorkspaceContext workspace, UUID feedbackId, FeedbackUsefulness usefulness, @Nullable String note) {
        return changeRating(workspace, feedbackId, usefulness, note);
    }

    public FeedbackResponseDTO clearRating(WorkspaceContext workspace, UUID feedbackId) {
        return changeRating(workspace, feedbackId, null, null);
    }

    private FeedbackResponseDTO changeRating(
            WorkspaceContext workspace,
            UUID feedbackId,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String note) {
        long developerId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        var current = lockResponse(workspace.id(), feedbackId, developerId);
        if (current.getUsefulness() == usefulness && Objects.equals(current.ratingNote(), note)) {
            return FeedbackResponses.dto(current);
        }
        var id = UUID.randomUUID();
        responses.appendActs(
                id,
                workspace.id(),
                feedbackId,
                name(current.getResolution()),
                name(usefulness),
                current.answerNote(),
                current.getAnswerId(),
                current.getAnsweredAt(),
                false,
                null,
                usefulness != null,
                note);
        return stored(workspace.id(), id);
    }

    public void removeComment(WorkspaceContext workspace, UUID feedbackId) {
        long developerId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        requireWritable(developerId);
        requireShown(workspace.id(), feedbackId, developerId, false);
        removal.lock(workspace.id(), feedbackId, developerId);
        var current = lockResponse(workspace.id(), feedbackId, developerId);
        if (current.getResolution() != FeedbackResolution.DISAGREE) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Hephaestus removes its comment only when you disagree.");
        }
        removal.ask(workspace.id(), feedbackId, developerId);
    }

    private FeedbackResponse lockResponse(long workspaceId, UUID feedbackId, long developerId) {
        requireWritable(developerId);
        var feedback = requireShown(workspaceId, feedbackId, developerId, true);
        if (visibility.withdrawn(workspaceId, feedbackId) || feedback.getState() == FeedbackState.REPLACED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This feedback is closed.");
        }
        return responses
                .findCurrent(workspaceId, feedbackId)
                .orElseGet(() -> FeedbackResponse.builder().build());
    }

    private FeedbackResponseDTO stored(long workspaceId, UUID id) {
        return FeedbackResponses.dto(
                responses.findByIdAndWorkspaceId(id, workspaceId).orElseThrow());
    }

    private static @Nullable String name(@Nullable Enum<?> value) {
        return value == null ? null : value.name();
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

package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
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

    /** A live comment can outlast the practice that its card needs to display the feedback. */
    @Transactional(readOnly = true)
    public FeedbackResponseDTO getResponse(WorkspaceContext workspace, UUID feedbackId) {
        long developerId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        if (!feedbackRepository.isShownToRecipient(workspace.id(), developerId, feedbackId)) throw unknown(feedbackId);
        return responses
                .findCurrent(workspace.id(), feedbackId)
                .map(FeedbackResponses::dto)
                .orElseGet(FeedbackResponseDTO::empty);
    }

    public FeedbackResponseDTO answer(
            WorkspaceContext workspace, UUID feedbackId, FeedbackResolution resolution, @Nullable String note) {
        return answer(
                workspace.id(), feedbackId, currentDeveloperLookup.currentDeveloperIdElseThrow(), resolution, note);
    }

    public FeedbackResponseDTO answer(
            long workspaceId, UUID feedbackId, long developerId, FeedbackResolution resolution, @Nullable String note) {
        var current = lockResponse(workspaceId, feedbackId, developerId);
        if (current.getResolution() == resolution && Objects.equals(current.answerNote(), note)) {
            return FeedbackResponses.dto(current);
        }
        if (current.getResolution() != resolution) {
            TransactionCallbacks.afterCommit(() -> trust.responded(resolution));
        }
        var id = UUID.randomUUID();
        responses.appendActs(
                id,
                workspaceId,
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
        return stored(workspaceId, id);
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
        if (!feedbackRepository.isShownToRecipient(workspace.id(), developerId, feedbackId)) throw unknown(feedbackId);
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
        var state = feedbackRepository
                .lockShownState(workspaceId, developerId, feedbackId)
                .orElseThrow(() -> unknown(feedbackId));
        if (visibility.withdrawn(workspaceId, feedbackId)
                || FeedbackState.REPLACED.name().equals(state)) {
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

    private static EntityNotFoundException unknown(UUID feedbackId) {
        return new EntityNotFoundException("Feedback", feedbackId.toString());
    }

    private void requireWritable(long developerId) {
        if (!removals.holdForAccount(developerId, Removals.AccountWrite.CONTENT)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Your account cannot change feedback responses.");
        }
    }
}

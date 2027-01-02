package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.CurrentResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MentoringProblems;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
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
    private final Removals removals;
    private final FeedbackResponseMeters trust;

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
        var same = current.map(CurrentResponse::dto)
                .filter(row -> row.resolution() == resolution
                        && row.usefulness() == usefulness
                        && Objects.equals(row.comment(), comment));
        if (same.isPresent()) return same.get();
        var replaced = current.filter(row -> !row.cleared());
        // A page from before the mark sends neither, so it names no answer. Its own answer is closed to admins below.
        if (request.adminsMayRead() != null
                && !Objects.equals(replaced.map(CurrentResponse::id).orElse(null), request.replacesId())) {
            throw new ErrorResponseException(HttpStatus.CONFLICT, MentoringProblems.changedSinceShown("answer"), null);
        }
        // A new comment or usefulness on the same resolution is no new answer.
        if (resolution != null
                && !resolution
                        .name()
                        .equals(current.map(CurrentResponse::resolution).orElse(null))) {
            TransactionCallbacks.afterCommit(() -> trust.responded(resolution));
        }
        // Admins read only what the page said that they read, and a change of an answer that was closed opens nothing.
        boolean adminsMayRead = Boolean.TRUE.equals(request.adminsMayRead())
                && replaced.map(CurrentResponse::adminsMayRead).orElse(true);
        return append(workspaceId, developerId, card, resolution, usefulness, comment, adminsMayRead);
    }

    public FeedbackResponseDTO clear(long workspaceId, UUID feedbackId, long developerId) {
        requireWritable(developerId);
        var card = requireShown(workspaceId, feedbackId, developerId, true);
        var cleared = responses.findCurrent(workspaceId, feedbackId).filter(CurrentResponse::cleared);
        if (cleared.isPresent()) return cleared.get().dto();
        return append(workspaceId, developerId, card, null, null, null, false);
    }

    @Transactional(readOnly = true)
    public FeedbackResponseDTO current(long workspaceId, UUID feedbackId, long developerId) {
        requireShown(workspaceId, feedbackId, developerId, false);
        return responses
                .findCurrent(workspaceId, feedbackId)
                .map(CurrentResponse::dto)
                .orElseGet(FeedbackResponseDTO::empty);
    }

    /** What is said on the work is one comment, whatever it explains. What is said in private has no row to answer. */
    private FeedbackResponseDTO append(
            long workspaceId,
            long developerId,
            DeliveredFeedback.Card card,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment,
            boolean adminsMayRead) {
        var original = card.comment();
        responses.append(
                UUID.randomUUID(),
                workspaceId,
                developerId,
                null,
                original == null ? null : original.intent().key(),
                original == null ? card.id() : null,
                resolution == null ? null : resolution.name(),
                usefulness == null ? null : usefulness.name(),
                comment,
                adminsMayRead);
        return responses.findCurrent(workspaceId, card.id()).orElseThrow().dto();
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

    static void validate(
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

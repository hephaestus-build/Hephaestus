package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.CurrentResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MentoringProblems;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.FindingDisputes;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

/** What a person answers to feedback about a Finding. A Dispute is part of the review, and every other answer stays here. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class FeedbackResponseService {

    private final FeedbackResponseRepository responses;
    private final FindingDisputes disputes;
    private final DeliveredFeedback delivered;
    private final PersonDataCopyFence copies;
    private final Removals removals;
    private final FeedbackResponseMeters trust;
    private final TransactionOperations transactions;

    /** What the person answered last to each of these Findings. Nobody answered one that is missing. */
    public Map<UUID, FeedbackResponseDTO> current(long workspaceId, long developerId, Collection<UUID> findings) {
        if (findings.isEmpty()) return Map.of();
        var said = disputes.of(workspaceId, developerId, findings);
        var current = new HashMap<UUID, FeedbackResponseDTO>();
        for (var row : responses.findCurrent(workspaceId, findings))
            current.put(row.target(), response(row, said.get(row.target())));
        said.forEach((finding, dispute) -> current.computeIfAbsent(finding, _ -> response(null, dispute)));
        return current;
    }

    /** A Dispute takes the place of the mark and the comment that the answer holds itself. */
    static FeedbackResponseDTO response(@Nullable CurrentResponse answer, FindingDisputes.@Nullable Said said) {
        if (said == null) return answer == null ? FeedbackResponseDTO.empty() : answer.dto();
        return answer == null
                ? CurrentResponse.disputedOnly(said.at(), said.reason())
                : answer.disputed(said.at(), said.reason());
    }

    private FeedbackResponseDTO current(long workspaceId, long developerId, UUID finding) {
        return current(workspaceId, developerId, List.of(finding)).getOrDefault(finding, FeedbackResponseDTO.empty());
    }

    public FeedbackResponseDTO respond(
            long workspaceId, UUID feedbackId, long developerId, FeedbackResponseRequestDTO request) {
        var resolution = request.resolution();
        validate(resolution, request.usefulness(), request.comment());
        var card = requireShown(workspaceId, feedbackId, developerId);
        boolean answered = write(workspaceId, developerId, card, () -> {
            var before = current(workspaceId, developerId, feedbackId);
            boolean same = before.resolution() == resolution
                    && before.usefulness() == request.usefulness()
                    && Objects.equals(before.comment(), request.comment());
            // A page from before the mark sends neither, so it names no answer. Its own answer is closed to admins
            // below.
            if (!same && request.adminsMayRead() != null && !Objects.equals(before.id(), request.replacesId()))
                throw new ErrorResponseException(
                        HttpStatus.CONFLICT, MentoringProblems.changedSinceShown("answer"), null);
            if (Boolean.TRUE.equals(request.removeComment())) delivered.withdraw(workspaceId, card);
            if (same) return false;
            boolean disputed = resolution == FeedbackResolution.DISAGREE;
            // An open Dispute keeps its reason, so another reason is a new Dispute.
            if (before.resolution() == FeedbackResolution.DISAGREE
                    && !(disputed && Objects.equals(before.comment(), request.comment())))
                disputes.takeBack(workspaceId, developerId, feedbackId);
            if (disputed) disputes.open(workspaceId, developerId, feedbackId, request.comment());
            keep(
                    workspaceId,
                    developerId,
                    card,
                    disputed ? null : resolution,
                    request.usefulness(),
                    disputed ? null : request.comment(),
                    Boolean.TRUE.equals(request.adminsMayRead()));
            // A new comment or usefulness on the same resolution is no new answer.
            return resolution != null && resolution != before.resolution();
        });
        if (answered && resolution != null) trust.responded(resolution);
        return current(workspaceId, developerId, feedbackId);
    }

    public FeedbackResponseDTO clear(long workspaceId, UUID feedbackId, long developerId) {
        var card = requireShown(workspaceId, feedbackId, developerId);
        write(workspaceId, developerId, card, () -> {
            if (current(workspaceId, developerId, feedbackId).resolution() == FeedbackResolution.DISAGREE)
                disputes.takeBack(workspaceId, developerId, feedbackId);
            keep(workspaceId, developerId, card, null, null, null, false);
            return true;
        });
        return current(workspaceId, developerId, feedbackId);
    }

    public FeedbackResponseDTO current(long workspaceId, UUID feedbackId, long developerId) {
        requireShown(workspaceId, feedbackId, developerId);
        return current(workspaceId, developerId, feedbackId);
    }

    /** Two answers of one person wait for each other here, so the second one reads the first. */
    private boolean write(long workspaceId, long developerId, DeliveredFeedback.Card card, BooleanSupplier change) {
        return Boolean.TRUE.equals(transactions.execute(_ -> {
            // A Dispute needs this fence, and an erasure can hold it while it waits for the item.
            copies.holdForCapture();
            if (!removals.holdForAccount(developerId, Removals.AccountWrite.CONTENT))
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Your account cannot change feedback responses.");
            delivered.hold(workspaceId, developerId, card);
            return change.getAsBoolean();
        }));
    }

    private void keep(
            long workspaceId,
            long developerId,
            DeliveredFeedback.Card card,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment,
            boolean adminsMayRead) {
        var current = responses.findCurrent(workspaceId, card.id()).filter(row -> !row.cleared());
        boolean clears = resolution == null && usefulness == null && comment == null;
        if (clears && current.isEmpty()) return;
        append(
                workspaceId,
                developerId,
                card,
                resolution,
                usefulness,
                comment,
                // Admins read only what the page said that they read, and a change of a closed answer opens nothing.
                adminsMayRead && current.map(CurrentResponse::adminsMayRead).orElse(true));
    }

    /** What is said on the work is one comment, whatever it explains. What is said in private has no row to answer. */
    private void append(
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
    }

    private DeliveredFeedback.Card requireShown(long workspaceId, UUID feedbackId, long developerId) {
        return delivered.read(workspaceId, developerId).stream()
                .filter(shown -> shown.id().equals(feedbackId))
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Feedback", feedbackId.toString()));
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

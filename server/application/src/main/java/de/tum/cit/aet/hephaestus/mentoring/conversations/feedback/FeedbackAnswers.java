package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringCardAnswers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The id of an answer names a card of recurring feedback or one Finding. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class FeedbackAnswers {
    private final RecurringCardAnswers cards;
    private final FeedbackResponseService findings;
    private final FeedbackResponseMeters meters;
    private final CurrentDeveloperLookup developer;

    public FeedbackResponseDTO replace(long workspace, UUID id, FeedbackResponseRequestDTO request) {
        if (Boolean.TRUE.equals(request.removeComment()) && request.resolution() != FeedbackResolution.DISAGREE)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Hephaestus removes its comment only when you disagree.");
        FeedbackResponseService.validate(request.resolution(), request.usefulness(), request.comment());
        long account = developer.currentDeveloperIdElseThrow();
        var answered = cards.answer(workspace, account, id, request);
        if (answered.isEmpty()) return findings.respond(workspace, id, account, request);
        if (answered.get().changed() && request.resolution() != null) meters.responded(request.resolution());
        return answered.get().response();
    }

    public FeedbackResponseDTO clear(long workspace, UUID id) {
        long account = developer.currentDeveloperIdElseThrow();
        return cards.clear(workspace, account, id).orElseGet(() -> findings.clear(workspace, id, account));
    }

    public FeedbackResponseDTO current(long workspace, UUID id) {
        long account = developer.currentDeveloperIdElseThrow();
        return cards.find(workspace, account, id).orElseGet(() -> findings.current(workspace, id, account));
    }
}

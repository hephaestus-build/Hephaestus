package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.ReviewFeedbackRepository.Fact;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.history.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.FeedbackAfterReviewDTO.Outcome;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Shows each reader the session decision and their confirmed deliveries in the review snapshot. */
@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewFeedbackRead {
    private final OwnerScope owners;
    private final CurrentDeveloperLookup developer;
    private final ReviewFeedbackRepository records;

    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Map<UUID, FeedbackAfterReviewDTO> read(long workspaceId, Collection<UUID> reviews, boolean own) {
        if (reviews.isEmpty()) return Map.of();
        Long account = own ? developer.currentDeveloperIdElseThrow() : null;
        owners.keepWorkspaceJob(workspaceId);
        var rows =
                records.facts(workspaceId, reviews, account).stream().collect(Collectors.groupingBy(Fact::getReviewId));
        var result = new HashMap<UUID, FeedbackAfterReviewDTO>();
        for (var id : reviews) {
            var facts = rows.getOrDefault(id, List.of());
            result.put(id, new FeedbackAfterReviewDTO(outcome(facts, false), own ? outcome(facts, true) : null));
        }
        return result;
    }

    static Outcome outcome(List<Fact> facts, boolean personal) {
        Outcome answer = Outcome.NO_FEEDBACK;
        for (var fact : facts) {
            if (fact.getPersonal() != personal) continue;
            if ("FEEDBACK".equals(fact.getRecordState())) return Outcome.FEEDBACK;
            answer = "OPEN".equals(fact.getRecordState()) ? Outcome.PENDING : reason(fact.getReason(), personal);
        }
        return answer;
    }

    static Outcome reason(@Nullable String reason, boolean personal) {
        if (reason == null) return Outcome.NO_FEEDBACK;
        var silence = SilenceReason.valueOf(reason);
        return switch (personal ? silence : silence.onWork()) {
            case NOTHING_TO_SAY -> Outcome.NOTHING_TO_SAY;
            case REVIEW_NOT_FINISHED -> Outcome.REVIEW_NOT_FINISHED;
            case NEWER_REVIEW -> Outcome.NEWER_REVIEW;
            case WORK_CHANGED -> Outcome.WORK_CHANGED;
            case CHECKS_ONLY -> Outcome.CHECKS_ONLY;
            case MODEL_UNAVAILABLE -> Outcome.MODEL_UNAVAILABLE;
            case WORK_ONLY -> Outcome.WORK_ONLY;
            case PERSON_ONLY -> Outcome.PERSON_ONLY;
            case NO_FEEDBACK -> Outcome.NO_FEEDBACK;
            case NOT_ENABLED -> Outcome.NOT_ENABLED;
            case NO_LINKED_AUTHOR -> Outcome.NO_LINKED_AUTHOR;
            case PERSON_NOT_ELIGIBLE -> Outcome.PERSON_NOT_ELIGIBLE;
            case NOT_WRITTEN -> Outcome.NOT_WRITTEN;
        };
    }
}

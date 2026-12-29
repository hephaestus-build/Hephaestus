package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.feedback.ReviewFeedbackRepository.Fact;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO.Outcome;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFeedbackModels;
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

/** Resolves the record against the texts and their copies in the snapshot of the review page. */
@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewFeedbackRead {
    private final OwnerScope owners;
    private final CurrentDeveloperLookup developer;
    private final ReviewFeedbackRepository records;
    private final ReviewFeedbackModels models;

    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Map<UUID, FeedbackAfterReviewDTO> read(long workspaceId, Collection<UUID> reviews, boolean own) {
        if (reviews.isEmpty()) return Map.of();
        Long account = own ? developer.currentDeveloperIdElseThrow() : null;
        owners.ofWorkspaceJob(workspaceId);
        var rows =
                records.facts(workspaceId, reviews, account).stream().collect(Collectors.groupingBy(Fact::getReviewId));
        var withheld = rows.values().stream()
                .flatMap(List::stream)
                .filter(fact -> fact.getTextState() == FeedbackState.WITHHELD
                        && fact.getStopReason() == FeedbackStopReason.NOT_COMPOSED)
                .map(Fact::getReviewId)
                .distinct()
                .toList();
        var withoutModel =
                withheld.isEmpty() ? List.<UUID>of() : models.reviewsWithoutFeedbackModel(workspaceId, withheld);
        var result = new HashMap<UUID, FeedbackAfterReviewDTO>();
        for (var id : reviews) {
            var facts = rows.getOrDefault(id, List.of());
            boolean missing = withoutModel.contains(id);
            result.put(
                    id,
                    new FeedbackAfterReviewDTO(
                            outcome(facts, false, missing), own ? outcome(facts, true, missing) : null));
        }
        return result;
    }

    /**
     * A posted copy wins even after a later stop. For a person, a text that reached READY also wins. After pending delivery,
     * a writing failure takes precedence over other reasons to withhold a personal text.
     */
    static Outcome outcome(List<Fact> facts, boolean personal, boolean missing) {
        boolean noModel = false;
        boolean pending = false;
        boolean notWritten = false;
        String reason = null;
        for (var fact : facts) {
            if (fact.getPersonal() != personal) continue;
            var state = fact.getTextState();
            if (state != null) {
                if (fact.getPosted()
                        || state == FeedbackState.DELIVERED
                        || (personal
                                && (state == FeedbackState.READY
                                        || state == FeedbackState.REPLACED
                                        || state == FeedbackState.FAILED))) return Outcome.FEEDBACK;
                pending |= state == FeedbackState.UNCONFIRMED;
                noModel |= missing
                        && state == FeedbackState.WITHHELD
                        && fact.getStopReason() == FeedbackStopReason.NOT_COMPOSED;
                if (personal && state == FeedbackState.WITHHELD) {
                    notWritten |= fact.getStopReason() == FeedbackStopReason.NOT_COMPOSED
                            || fact.getStopReason() == FeedbackStopReason.STEP_LIMIT;
                }
            } else {
                pending |= "OPEN".equals(fact.getRecordState());
                reason = fact.getReason();
            }
        }
        if (pending) return Outcome.PENDING;
        if (noModel) return Outcome.NO_MODEL;
        if (notWritten) return Outcome.NOT_WRITTEN;
        return reason(reason, personal);
    }

    static Outcome reason(@Nullable String reason, boolean personal) {
        if (reason == null) return Outcome.NO_FEEDBACK;
        var silence = SilenceReason.valueOf(reason);
        return switch (personal ? silence : silence.onWork()) {
            case NOTHING_TO_SAY -> Outcome.NOTHING_TO_SAY;
            case REVIEW_NOT_FINISHED -> Outcome.REVIEW_NOT_FINISHED;
            case NEWER_REVIEW -> Outcome.NEWER_REVIEW;
            case WORK_CHANGED -> Outcome.WORK_CHANGED;
            case OBSERVATIONS_ONLY -> Outcome.OBSERVATIONS_ONLY;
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

package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRunDetails;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunHistory;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.work.spi.OpenWork;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The calls of a review for staff, on the page and over MCP. This service decides whether the reader reads the review
 * and its work now. {@link RunHistory} then decides for each run whether its kept text may still open.
 *
 * <p>It has no transaction of its own, because {@link OpenWork} can ask the tool of the item. For staff, the calls of a
 * personal review are not read at all ({@link ReviewRunDetails}).
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewStepsService {
    private final RunHistory history;
    private final ReviewSummaryQueryService reviews;
    private final WorkReadAccess access;
    private final OpenWork work;

    /** Every call. A trial the reader cannot read appears as an unknown review. */
    public ReviewCallsDTO ofReview(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = reviews.requireForTrialReader(workspaceId, reviewId, readerAccountId);
        var state = ReviewContentStates.of(review);
        if (state != ReviewContentState.SHOWN) return new ReviewCallsDTO(reviewId, state, List.of(), List.of());
        var calls = mayOpen(workspaceId, review, readerAccountId)
                ? ReviewRunDetails.of(review, () -> history.calls(reader(workspaceId, readerAccountId), reviewId))
                : null;
        return calls == null
                ? new ReviewCallsDTO(reviewId, ReviewContentState.HIDDEN, List.of(), List.of())
                : new ReviewCallsDTO(reviewId, state, calls, List.of());
    }

    /** One call. A call of a review that the reader does not read is unknown. */
    public ReviewCallDetailDTO one(long workspaceId, UUID reviewId, UUID callId, long readerAccountId) {
        var review = reviews.requireForTrialReader(workspaceId, reviewId, readerAccountId);
        if (ReviewContentStates.of(review) != ReviewContentState.SHOWN
                || !mayOpen(workspaceId, review, readerAccountId)) throw unknown(callId);
        var call =
                ReviewRunDetails.of(review, () -> history.call(reader(workspaceId, readerAccountId), reviewId, callId));
        if (call == null) throw unknown(callId);
        return call.orElseThrow(() -> unknown(callId));
    }

    private static RunHistory.Reader reader(long workspaceId, long accountId) {
        return new RunHistory.Reader(workspaceId, accountId, null, () -> true);
    }

    /** The calls of a trial show lines of the work, and of the issues it links, to the admin who tried the practice. */
    private boolean mayOpen(long workspaceId, Review review, long readerAccountId) {
        return review.getOrigin() != ReviewOrigin.TRIAL
                || (access.permitsTrialQuotes(review, readerAccountId)
                        && work.opens(workspaceId, PersonAct.fromPrincipal(), review.getItemId()));
    }

    private static EntityNotFoundException unknown(UUID callId) {
        return new EntityNotFoundException("Review call", callId.toString());
    }
}

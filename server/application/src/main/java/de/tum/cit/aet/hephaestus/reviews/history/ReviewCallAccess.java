package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRunDetails;
import de.tum.cit.aet.hephaestus.reviews.runs.RunCall;
import de.tum.cit.aet.hephaestus.reviews.runs.RunHistory;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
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
@NamedInterface(name = "run-records", propagate = false)
public class ReviewCallAccess {
    private final RunHistory history;
    private final ReviewSummaryQueryService reviews;
    private final WorkReadAccess access;
    private final OpenWork work;

    /** Every call. A trial the reader cannot read appears as an unknown review. */
    public @Nullable List<RunCall.Read> ofReview(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = reviews.requireForTrialReader(workspaceId, reviewId, readerAccountId);
        if (ReviewContentStates.of(review) != ReviewContentState.SHOWN
                || !mayOpen(workspaceId, review, readerAccountId)) return null;
        return ReviewRunDetails.of(review, () -> history.calls(reader(workspaceId), reviewId));
    }

    @NamedInterface(name = "run-records", propagate = false)
    public record Subject(boolean trial, long itemId) {}

    public Subject subject(long workspaceId, UUID reviewId) {
        var review = reviews.require(workspaceId, reviewId);
        return new Subject(review.getOrigin() == ReviewOrigin.TRIAL, review.getItemId());
    }

    /** One call. A call of a review that the reader does not read is unknown. */
    public RunCall.Read one(long workspaceId, UUID reviewId, UUID callId, long readerAccountId) {
        var review = reviews.requireForTrialReader(workspaceId, reviewId, readerAccountId);
        if (ReviewContentStates.of(review) != ReviewContentState.SHOWN
                || !mayOpen(workspaceId, review, readerAccountId)) throw unknown(callId);
        var call = ReviewRunDetails.of(review, () -> history.call(reader(workspaceId), reviewId, callId));
        if (call == null) throw unknown(callId);
        return call.orElseThrow(() -> unknown(callId));
    }

    private static RunHistory.Reader reader(long workspaceId) {
        return RunHistory.Reader.of(workspaceId, PersonAct.fromPrincipal(), false, () -> true);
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

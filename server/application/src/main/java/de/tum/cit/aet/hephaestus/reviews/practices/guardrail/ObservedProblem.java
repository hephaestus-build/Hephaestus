package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import java.util.UUID;

/**
 * One admitted problem of a sealed review, with the facts that the server holds about it.
 *
 * @param version the head of the work that the review read
 * @param mode the feedback mode of the problem's practice when the copy is checked
 * @param outcome the outcome of the problem's result; only a Not met result states a problem on the work
 * @param readableOnWork whether every reader of the work may read the result, as {@code PublicReviewEligibility} decides
 * @param excluded whether the person's confirmed exclusion leaves the problem out of the copy
 * @param label the problem's stored summary, which the copy repeats verbatim when the problem is required
 * @param statement the problem's stored explanation, which the copy repeats verbatim when the problem is required
 */
public record ObservedProblem(
        UUID problemId,
        UUID resultId,
        UUID reviewId,
        long developerId,
        String version,
        FeedbackMode mode,
        ResultOutcome outcome,
        boolean readableOnWork,
        boolean excluded,
        Severity severity,
        String label,
        String statement) {}

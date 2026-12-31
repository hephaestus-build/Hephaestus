package de.tum.cit.aet.hephaestus.reviews.contract;

import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A review closed one target of an item: one practice, for one person or for the work. It carries the result of the
 * target, or why the target has none. It is published once, inside the transaction that closes the target, and the
 * exception of a listener that runs in that transaction takes the close back. The rows of a result are written before,
 * and the transaction then holds the item's lock.
 *
 * @param runId the run of the target; null when no run of a workflow made the result
 * @param results the result of the target, or empty
 * @param withoutResult the target when it has no result, or empty
 */
public record ResultsAdmitted(
        long workspaceId,
        long itemId,
        UUID reviewId,
        @Nullable UUID runId,
        List<Admitted> results,
        List<WithoutResult> withoutResult) {
    public ResultsAdmitted {
        results = List.copyOf(results);
        withoutResult = List.copyOf(withoutResult);
    }

    /**
     * @param aboutAccountId the Hephaestus account whose contribution the result is about; null when it is about the
     *     work. A person who never signed in has an unclaimed account, so the id alone does not mean that somebody
     *     can read feedback
     * @param aboutRole that account's role on the item; null exactly when {@code aboutAccountId} is
     * @param lapsed the name of the {@code NoLongerHolds} reason why the result already says nothing that holds when it
     *     is stored, such as a newer result or changed work; null when it holds or nobody can tell
     */
    public record Admitted(
            UUID resultId,
            long practiceId,
            long practiceVersionId,
            @Nullable Long workflowVersionId,
            @Nullable Long aboutAccountId,
            @ContentFree @Nullable String aboutRole,
            @ContentFree String outcome,
            @ContentFree @Nullable String lapsed,
            List<ProblemNews> problems) {
        public Admitted {
            problems = List.copyOf(problems);
        }
    }

    /**
     * A target that closed without a result. It says nothing about the work.
     *
     * @param aboutAccountId whom the practice would have been about; null when it is about the work
     * @param reason the code of the gap, such as UNAVAILABLE, WITHHELD or STOPPED; CHECKED when the workflow finished
     *     and gave no result
     */
    public record WithoutResult(
            long practiceId,
            long practiceVersionId,
            @Nullable Long aboutAccountId,
            @ContentFree @Nullable String aboutRole,
            @ContentFree String reason) {}

    /**
     * @param severity what this result says about the seriousness: CRITICAL, MAJOR, MINOR or TRIVIAL; null when it does
     *     not see the problem
     */
    public record ProblemNews(
            UUID problemId,
            News news,
            @ContentFree @Nullable String severity) {}

    public enum News {
        /** No earlier result saw this problem. */
        FIRST,
        /** An earlier result saw it, and this one sees it too. */
        AGAIN,
        /** An earlier result saw it, and this one, at a later revision, does not. */
        REPAIRED,
        /** An earlier result saw it, and this one, at the same revision, does not. */
        WITHDRAWN
    }
}

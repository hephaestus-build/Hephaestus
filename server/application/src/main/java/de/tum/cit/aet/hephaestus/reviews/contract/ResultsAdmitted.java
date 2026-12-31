package de.tum.cit.aet.hephaestus.reviews.contract;

import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Reviews admitted these results of one item. It is published inside the admission's transaction, under the item's
 * lock and after every row is written. A listener that runs in that transaction sees the rows, and its exception takes
 * the admission back.
 *
 * @param runId the run that closed with these results; null when no run of a workflow made them
 */
public record ResultsAdmitted(
        long workspaceId,
        long itemId,
        UUID reviewId,
        @Nullable UUID runId,
        List<Admitted> results) {
    public ResultsAdmitted {
        results = List.copyOf(results);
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

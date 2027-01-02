package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Question;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * How the checks that stand now add up for each question. A summary counts pieces of work, and each piece counts once,
 * whatever its size. It is computed on each read and stored nowhere.
 *
 * <p>Only answers to the same question are comparable, so nothing is added up over questions: a learning entry collects
 * the questions that link to it, and has no status. A question without an expectation is left out.
 */
public interface CheckSummaries {
    /** The days that a status looks back. */
    int STATUS_DAYS = 90;

    /**
     * The questions with a check about work since {@code since}, by id. It asks the tools what the reader can open, so
     * the caller holds no transaction.
     */
    List<Summary> read(long workspaceId, long readerId, Scope scope, Instant since);

    /**
     * @param mine only how the reader worked, else all work that the reader can open
     * @param parentItem only work in this item, such as a repository
     */
    record Scope(boolean mine, @Nullable Long parentItem) {}

    /**
     * @param met pieces of work whose checks are all met
     * @param notMet pieces of work of which no check is met, also not partly
     * @param partlyMet the pieces between the two
     * @param inconclusive pieces that no check could decide
     * @param notApplicable pieces that the question does not apply to
     * @param notChecked pieces that a review had to leave out as a whole. Null for the reader's own work, because what
     *     was left out names nobody
     * @param status of the last {@link #STATUS_DAYS} days, whatever {@code since} is. Only for the reader's own work:
     *     a repository or a workspace has counts
     * @param change what became of it lately. Null when there is too little work, or nothing that stands out
     */
    record Summary(
            Question question,
            int met,
            int partlyMet,
            int notMet,
            int inconclusive,
            int notApplicable,
            @Nullable Integer notChecked,
            @Nullable Status status,
            @Nullable Change change) {}

    @Schema(name = "QuestionStatus")
    enum Status {
        NOT_ENOUGH_YET,
        GOING_WELL,
        MIXED,
        NEEDS_ATTENTION
    }

    @Schema(name = "QuestionChange")
    enum Change {
        IMPROVING,
        DECLINING
    }
}

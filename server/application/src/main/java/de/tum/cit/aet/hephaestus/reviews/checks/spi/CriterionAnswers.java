package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the reviews say about the work of one person, by the question that they ask. A question belongs to one workflow
 * and keeps its id when its words change. {@link #problems} and {@link #courses} read only for that person and ask the
 * tools what they can open, so the caller holds no transaction.
 *
 * <p>Only {@code NOT_MET} is a problem. {@code PARTLY_MET} is none, but the work is not clean either.
 */
public interface CriterionAnswers {

    /** The pieces of work in a row without a problem after which one counts as solved. */
    int CLEAN_NEEDED = 3;

    /**
     * The problems that stand now, one for each piece of work, newest first. An answer that was corrected, replaced or
     * closed by a change of the work does not stand.
     */
    List<Problem> problems(long workspaceId, long accountId, long criterionId, Instant since);

    /**
     * The questions with a problem of this person that stands now and is not older than {@code since}. The person may
     * not be able to open the work of each of them: {@link #problems} leaves that work out.
     */
    Set<Long> unmet(long workspaceId, long accountId, Instant since);

    /** What became of the problems that something was written about, by its id. */
    Map<UUID, Course> courses(long workspaceId, long accountId, Collection<Written> written);

    /** What this person says now against all of these problems, or null while they accept one of them. */
    @Nullable
    Disagreement disagreement(long workspaceId, long accountId, Set<UUID> problems);

    /**
     * This person disputes what explains these problems of their own work: each finding, or the answer itself where no
     * finding explains it. Everyone who can read the review sees who said it and why, so the form says so before. What
     * they dispute already stays as it is.
     */
    void disagree(long workspaceId, long accountId, Set<UUID> checks, @Nullable String reason);

    /** Takes back what this person said against these problems, as far as no admin decided about it. */
    void agree(long workspaceId, long accountId, Set<UUID> checks);

    /** What these versions of questions ask, by the version. */
    Map<Long, Question> questions(long workspaceId, Collection<Long> versions);

    /**
     * @param criterion the id of the question, the same for all its versions
     * @param basedOn the learning entries that it rests on, in their order. Empty when it rests on something else
     * @param relevantTo the learning entries that its answer also says something about
     * @param asked whether a workflow in use asks it now, in these or other words
     */
    record Question(long criterion, String words, List<Long> basedOn, Set<Long> relevantTo, boolean asked) {
        public Question {
            basedOn = List.copyOf(basedOn);
            relevantTo = Set.copyOf(relevantTo);
        }
    }

    /** @param checks the problems that the text rests on */
    record Written(UUID id, long criterionId, Instant at, Set<UUID> checks) {
        public Written {
            checks = Set.copyOf(checks);
        }
    }

    /**
     * @param at when the review answered. An answer that a person corrected later is no newer
     * @param version the version of the question that was answered
     * @param answer the label of the chosen option
     * @param backfill whether a review of work from before the reviews began found it
     */
    record Problem(
            UUID check,
            UUID review,
            long item,
            Instant at,
            long version,
            String question,
            String answer,
            boolean backfill,
            List<Conclusion> findings) {
        public Problem {
            findings = List.copyOf(findings);
        }
    }

    /** A finding that explains the answer, at the version that it explains it with. */
    record Conclusion(UUID finding, UUID version, String statement) {}

    /**
     * @param problems the ones it was written about, as far as they still count and this person can open their work
     * @param closed the others. A text that rests on one of them must not be shown
     * @param clean the work in a row without a problem since then, oldest first, at most {@link #CLEAN_NEEDED}
     * @param questionChangedAt when one of the questions got other words, or null
     * @param disagreement what this person says against all of the problems, or null while they accept one of them. A
     *     decision of an admin ends it
     */
    record Course(
            List<Problem> problems,
            Set<UUID> closed,
            List<Clean> clean,
            @Nullable Instant questionChangedAt,
            @Nullable Disagreement disagreement) {
        public Course {
            problems = List.copyOf(problems);
            closed = Set.copyOf(closed);
            clean = List.copyOf(clean);
        }

        /** When the last of the needed pieces came back clean. A later problem does not undo it. */
        public @Nullable Instant resolvedAt() {
            return clean.size() < CLEAN_NEEDED ? null : clean.getLast().at();
        }
    }

    /** @param at when the last of the problems was disputed */
    record Disagreement(Instant at, @Nullable String reason) {}

    record Clean(UUID check, UUID review, long item, Instant at) {}
}

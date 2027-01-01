package de.tum.cit.aet.hephaestus.reviews.contract;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a stored check says, for a listener of {@link ChecksAdmitted} that plans feedback. The caller checks who may
 * read it.
 */
public interface AdmittedFindings {
    /** The check has to exist in this workspace. */
    Findings of(long workspaceId, UUID checkId);

    /**
     * What the newest review said about each of these problems, without checks that a person marked as incorrect. A
     * problem of which nothing is left has no entry.
     */
    Map<UUID, Said> newest(long workspaceId, Collection<UUID> problemIds);

    /**
     * @param aboutAccountId whom the check is about; null when it is about nobody that Hephaestus knows
     * @param history whether an upgrade carried the check over from an earlier release
     * @param seen whether that review saw the problem
     * @param statement the words of the review; null when they are gone
     * @param quotes the exact words of the same item that the review rests on, without the values of credentials
     */
    record Said(
            UUID checkId,
            UUID reviewId,
            Instant reviewedAt,
            long practiceId,
            @Nullable Long aboutAccountId,
            @Nullable String aboutRole,
            boolean history,
            boolean seen,
            @Nullable String severity,
            @Nullable String statement,
            @Nullable String explanation,
            @Nullable String nextStep,
            List<Quote> quotes) {
        public Said {
            quotes = List.copyOf(quotes);
        }
    }

    record Quote(@Nullable String path, @Nullable Integer line, String text) {}

    /**
     * @param revision the revision of the item that the review read; null when the item has none
     * @param automatic whether the review recorded, with its first check of the practice, that feedback of the
     *     practice may appear without a question of the person
     * @param problems the problems that the check saw, in the order of the check
     */
    record Findings(@Nullable String revision, boolean automatic, List<Finding> problems) {
        public Findings {
            problems = List.copyOf(problems);
        }
    }

    /** @param lines the quotes that name lines of a file of the item, without the lines that a change removed */
    record Finding(UUID problemId, @Nullable String statement, List<Lines> lines) {
        public Finding {
            lines = List.copyOf(lines);
        }
    }

    /** @param source the kind of source that the quote is from */
    record Lines(
            String source, String path, int from, @Nullable Integer to) {}
}

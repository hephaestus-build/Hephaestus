package de.tum.cit.aet.hephaestus.reviews.contract;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a stored result says, for a listener of {@link ResultsAdmitted} that plans feedback. The caller checks who may
 * read it.
 */
public interface AdmittedFindings {
    /** The result has to exist in this workspace. */
    Findings of(long workspaceId, UUID resultId);

    /**
     * @param revision the revision of the item that the review read; null when the item has none
     * @param automatic whether the review recorded, with its first result of the practice, that feedback of the
     *     practice may appear without a question of the person
     * @param problems the problems that the result saw, in the order of the result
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

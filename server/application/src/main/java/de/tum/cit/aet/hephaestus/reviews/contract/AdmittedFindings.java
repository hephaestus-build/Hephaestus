package de.tum.cit.aet.hephaestus.reviews.contract;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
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
     * @param feedbackMode the mode that the review recorded for the practice with its first result; null when it
     *     recorded none
     * @param problems the problems that the result saw, in the order of the result
     */
    record Findings(@Nullable String revision, @Nullable FeedbackMode feedbackMode, List<Finding> problems) {
        public Findings {
            problems = List.copyOf(problems);
        }
    }

    /** @param lines the quotes from the changed files of the item, as they are after the change */
    record Finding(UUID problemId, @Nullable String statement, List<Lines> lines) {
        public Finding {
            lines = List.copyOf(lines);
        }
    }

    record Lines(String path, int from, @Nullable Integer to) {}
}

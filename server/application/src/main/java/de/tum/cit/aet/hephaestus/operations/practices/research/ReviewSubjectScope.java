package de.tum.cit.aet.hephaestus.operations.practices.research;

import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.ReviewSubjectRow;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Whether a whole review is about authorised participants only. Whole-review facts that are not
 * about one result — model usage, assignment counts and listing sizes — are exported only for
 * {@link #ALL_SUBJECTS_PARTICIPATING}. Any other value is the typed reason they are withheld. Usage
 * is never split or allocated to a person.
 *
 * <p>Consent decides only between the first two values. The other two follow from the recorded facts alone. A label
 * that relied on the grant of a person who is no participant could become wrong when that person withdraws, and no
 * removal would be owed for it.
 */
enum ReviewSubjectScope {
    /**
     * Every recorded assignment names its subject: by its result, or by the developer an unjudged ITEM
     * assignment recorded. Every subject so named, in or out of the window, is an authorised participant.
     */
    ALL_SUBJECTS_PARTICIPATING,
    /** Every assignment and result names its subject, and at least one of them has no current grant. */
    INCLUDES_NON_PARTICIPANT,
    /**
     * An assignment has neither a result nor a usable recorded developer, or a result has no developer,
     * so who it is about is not known. A person without a current grant can be among the others.
     */
    ATTRIBUTION_UNKNOWN,
    /**
     * The review has no recorded assignments, as migrated reviews do; its population is unknown. Its results can name a
     * person without a current grant.
     */
    ASSIGNMENTS_NOT_RECORDED;

    static ReviewSubjectScope of(@Nullable ReviewSubjectRow row, Set<Long> participants) {
        if (row == null || row.assignments() == 0) return ASSIGNMENTS_NOT_RECORDED;
        if (row.unattributedAssignments() > 0
                || row.unattributedResults() > 0
                || row.developers().isEmpty()) {
            return ATTRIBUTION_UNKNOWN;
        }
        return participants.containsAll(row.developers()) ? ALL_SUBJECTS_PARTICIPATING : INCLUDES_NON_PARTICIPANT;
    }
}

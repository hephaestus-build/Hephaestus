package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewRepositoryPreparer.PreparedReview;
import java.util.Set;

/** The people whose decisions apply to the pinned range of a change. */
public interface ScmRangeAuthors {
    /**
     * @param userIds the known people of the range
     * @param onlyCommitted those of them who are neither author nor co-author of a commit
     * @param complete false when the range also names somebody who is not known
     */
    record People(Set<Long> userIds, Set<Long> onlyCommitted, boolean complete) {
        public static final People NONE = new People(Set.of(), Set.of(), true);
    }

    People of(PreparedReview range);
}

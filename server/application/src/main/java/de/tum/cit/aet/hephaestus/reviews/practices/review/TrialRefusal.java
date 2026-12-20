package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.web.LabelDTO;
import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;

/**
 * Why a trial cannot run a practice version on an item, worded once for every surface. A client reads the label
 * code; the text is the fallback with the next step. The gate stays closed for each of them: a version that
 * Hephaestus does not review, or cannot capture for the item, has nothing to show.
 */
public enum TrialRefusal {
    OTHER_KIND,
    NOT_REVIEWED_BY_HEPHAESTUS,
    UNOFFERED_CAPABILITIES,
    UNCAPTURABLE_READS;

    public LabelDTO label() {
        return MentoringCopy.label(MentoringCopy.code("trial.refused.", this));
    }
}

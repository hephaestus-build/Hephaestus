package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import org.springframework.modulith.NamedInterface;

/**
 * Why a review request cannot start, worded once for every surface. A client reads the label code; the text is the
 * fallback. {@link #OWN_AI_CHOICE} is for the person whose own AI choice stops the request. Anyone else's request
 * starts a review that withholds the practices, and their trial reads {@link #CANNOT_TRY}.
 */
@NamedInterface(name = "review", propagate = false)
public enum ReviewRefusal {
    ADDRESS_UNKNOWN,
    TRIAL_KIND_UNREADABLE,
    VERSION_NOT_AVAILABLE,
    WORKSPACE_INACTIVE,
    PRACTICES_DISABLED,
    EVENT_REVIEWS_DISABLED,
    REQUESTED_REVIEWS_DISABLED,
    NO_PRACTICE,
    PRACTICES_NOT_ELIGIBLE,
    FEEDBACK_MODE_OFF,
    ALREADY_CURRENT,
    OCCASION_EVIDENCE_UNAVAILABLE,
    COMMIT_AUTHOR_UNKNOWN,
    COMMITS_UNREADABLE,
    CANNOT_TRY,
    OWN_AI_CHOICE,
    /** The workspace takes no board reviews. */
    BOARD_REVIEWS_OFF,
    /** For a board review: the person who asks has not chosen yet which AI may work with them. */
    NO_AI_CHOICE,
    /** For a board review: the person who asks allows AI, and every ready review model is outside their choice. */
    NO_ALLOWED_AI,
    OUT_OF_REVIEW_SCOPE,
    /** Another connection of the workspace reviews and writes in this repository. */
    OTHER_CONNECTION,
    BOT_WORK,
    CASE_REPOSITORY_UNCONFIRMED,
    CASE_SOURCE_MISSING,
    /** The tool of the work did not confirm that the person can read it now, so no copy was kept. */
    CASE_WORK_UNREADABLE;

    public LabelDTO label() {
        return MentoringCopy.label(MentoringCopy.code("review.refused.", this));
    }
}

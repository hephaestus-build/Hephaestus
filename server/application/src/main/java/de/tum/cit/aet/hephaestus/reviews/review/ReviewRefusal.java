package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import org.springframework.modulith.NamedInterface;

/**
 * Why a review request cannot start, worded once for every surface. A client reads the label code; the text is the
 * fallback. A person's AI choice has its own code only for that person, because the choice is private (ADR
 * 0125 decision 1). Anyone else's request starts a review that withholds the practices, and their trial reads
 * {@link #CANNOT_TRY}.
 */
@NamedInterface(name = "review", propagate = false)
public enum ReviewRefusal {
    ADDRESS_UNKNOWN,
    TRIAL_KIND_UNREADABLE,
    VERSION_NOT_NAMEABLE,
    NO_READABLE_VERSION,
    VERSION_ENDED,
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
    /** For a private review: the person who asks has not chosen yet which AI may work with them. */
    NO_AI_CHOICE,
    /** For a private review: the person who asks allows AI, and every ready review model is outside their choice. */
    NO_ALLOWED_AI,
    OUT_OF_REVIEW_SCOPE,
    BOT_WORK,
    TEAM_AI_NOT_PERMITTED,
    CASE_REPOSITORY_UNCONFIRMED,
    CASE_SOURCE_MISSING,
    REPOSITORY_OUT_OF_SCOPE,
    SCAN_NEEDS_REPOSITORY,
    SCAN_NEEDS_FILE_PRACTICE,
    DEFAULT_BRANCH_ONLY,
    SETUP_SELECTS_NO_PRACTICE,
    SETUP_PRACTICES_STOPPED,
    SETUP_NOT_TEAM,
    SETUP_OTHER_KIND,
    SETUP_NOT_REPOSITORY,
    TEAM_REPOSITORY_REVIEW_UNAVAILABLE,
    PERSONAL_REPOSITORY_REVIEW,
    SETUP_WITHOUT_BUDGET;

    public LabelDTO label() {
        return MentoringCopy.label(MentoringCopy.code("review.refused.", this));
    }
}

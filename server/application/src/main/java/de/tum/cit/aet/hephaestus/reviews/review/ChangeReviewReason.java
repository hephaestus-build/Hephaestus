package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "review", propagate = false)
public enum ChangeReviewReason {
    REVIEWS_OFF,
    NO_MATCHING_PRACTICE,
    AUTHOR_NOT_MEMBER,
    OUT_OF_SCOPE,
    BOT,
    ALREADY_CURRENT,
    WAITING,
    UNAVAILABLE,
    ITEM_CLOSED,
    START_UNCONFIRMED,
    WITHHELD;

    public LabelDTO explanation() {
        return MentoringCopy.label(MentoringCopy.code("review.change.", this));
    }

    /** Other people's consent and account settings stay private, also in setup. */
    static @Nullable ChangeReviewReason of(LastChangeReviewRepository.Decision decision) {
        if (decision.startUnconfirmed()) return START_UNCONFIRMED;
        if (decision.reviewId() != null) return null;
        if (decision.state() == null || "WAITING".equals(decision.state()) || "RECORDED".equals(decision.state()))
            return WAITING;
        return switch (decision.occasion()) {
            case "PRACTICES_DISABLED", "GATE_WITHHELD" -> REVIEWS_OFF;
            case "NO_ACTIVE_PRACTICE" -> NO_MATCHING_PRACTICE;
            case "SUBJECT_UNLINKED" -> AUTHOR_NOT_MEMBER;
            case "OUT_OF_REVIEW_SCOPE" -> OUT_OF_SCOPE;
            case "BOT_AUTHOR", "BOT_REVIEWER" -> BOT;
            case "ALREADY_CURRENT" -> ALREADY_CURRENT;
            case "ITEM_CLOSED" -> ITEM_CLOSED;
            case "ITEM_GONE", "ITEM_NOT_VISIBLE", "SOURCE_UNAVAILABLE", "OCCASION_EVIDENCE_UNAVAILABLE" -> UNAVAILABLE;
            case null -> UNAVAILABLE;
            default -> WITHHELD;
        };
    }
}

package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import java.util.UUID;

/**
 * The one read of whether the team AI rule lets a review send content to an AI model. A review is team work when its
 * audience is {@link ReviewAudience#TEAM} or one of its items is a team item. No caller classifies a review itself.
 */
public interface TeamAiReviewCheck {
    /**
     * True for a review that is no team work, and for team work that the workspace permits. False for team work that it
     * does not permit, and for a review that the workspace does not hold. A failed read throws: it is neither an answer
     * nor a reason to record.
     *
     * <p>It answers for the team rule only. Member choices, model rules, suppression and budgets are separate checks.
     */
    boolean permits(long workspaceId, UUID reviewId);
}

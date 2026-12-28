package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.UUID;

/**
 * The one read of whether the workspace lets AI read shared work, which a board is (ADR 0165). Only a review with the
 * audience {@link ReviewAudience#BOARD} asks for it. No caller classifies a review itself.
 */
public interface SharedWorkAiCheck {
    /**
     * True for a review of a person's work, and for a board review that the workspace permits. False for a board
     * review that it does not permit, and for a review that the workspace does not hold. A failed read throws: it is
     * neither an answer nor a reason to record.
     *
     * <p>It answers for this rule only. Member choices, model rules, suppression and budgets are separate checks.
     */
    boolean permits(long workspaceId, UUID reviewId);

    /** Whether a board review can still supply feedback. Held checks require a transaction. */
    BoardUse boardUse(long workspaceId, UUID reviewId, boolean held);

    enum BoardUse {
        ALLOWED,
        WAIT,
        BOARD_REVIEWS_OFF,
        CONSENT_CHANGED,
        AUTHORIZATION_CHANGED
    }
}

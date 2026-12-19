package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.util.UUID;

/** Removes another module's records about a personal goal when its owner forgets the goal. */
public interface PersonalGoalForgetContributor {
    /**
     * Delete the records about the forgotten goal.
     *
     * <p>Called inside the Forget transaction, bound to the goal's owner: a failure rolls the Forget back.
     *
     * @param accountId the goal's owner
     * @param goalId the forgotten goal
     */
    void goalForgotten(long accountId, UUID goalId);
}

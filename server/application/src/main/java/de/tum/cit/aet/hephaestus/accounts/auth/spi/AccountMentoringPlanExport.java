package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Reads what the owner changed for themself in Mentoring Plans, also in a workspace that the owner left. An export holds
 * the changes as they were when it was made: a later change does not end it, as with the owner's settings.
 */
public interface AccountMentoringPlanExport {
    List<Milestone> milestones(long accountId);

    /**
     * One milestone that the owner changed.
     *
     * @param milestone the key of the milestone in the plan
     */
    record Milestone(
            String workspace,
            UUID planId,
            String milestone,
            int daysLater,
            boolean leftOut,
            @Nullable Instant doneAt) {}
}

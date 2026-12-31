package de.tum.cit.aet.hephaestus.mentoring.feedback.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeGuard;
import java.util.ArrayList;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Refuses a purge while nobody knows whether a comment of a work session is on the work. The purge deletes the send,
 * which is the only record of that comment, and with it the question to a person ({@link ItemSends#settle}). The answer
 * ends the wait, so a comment that is only uncertain never holds a purge that a person can still decide.
 *
 * <p>It has no order, so it runs after the guard of the writes under way: such a write can end as uncertain meanwhile.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class UnsettledSendPurgeGuard implements WorkspacePurgeGuard {
    private final OwnerScope owners;
    private final ItemSends sends;

    @Override
    public Optional<String> reasonToWait(long workspaceId) {
        var reasons = new ArrayList<String>();
        // The rest of the purge keeps its own scope.
        owners.inWorkspaceJob(workspaceId, () -> {
            if (sends.anyUncertain(workspaceId))
                reasons.add("Hephaestus does not know whether one of its comments is on the work. Open the review of"
                        + " that work and say whether the comment is there. Then delete the workspace.");
        });
        return reasons.stream().findFirst();
    }
}

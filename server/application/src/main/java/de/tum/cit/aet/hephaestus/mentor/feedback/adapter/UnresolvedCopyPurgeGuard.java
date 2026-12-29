package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Refuses a purge while a comment on the work may still be written. The guards run before the purge ends the
 * connections, and the check of such a comment needs its connection.
 */
@Component
@RequiredArgsConstructor
class UnresolvedCopyPurgeGuard implements WorkspacePurgeGuard {
    private final FeedbackCopyCleanupCustody custody;

    @Override
    public void verifyQuiescent(Long workspaceId) {
        custody.requireSettled(workspaceId);
    }
}

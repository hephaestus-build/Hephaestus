package de.tum.cit.aet.hephaestus.mentoring.feedback.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeGuard;
import java.util.Objects;
import java.util.Optional;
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
    public Optional<String> reasonToWait(long workspaceId) {
        try {
            custody.requireSettled(workspaceId);
            return Optional.empty();
        } catch (PersonDataCopyUnresolved refusal) {
            return Optional.of(Objects.requireNonNull(refusal.getReason()));
        }
    }
}

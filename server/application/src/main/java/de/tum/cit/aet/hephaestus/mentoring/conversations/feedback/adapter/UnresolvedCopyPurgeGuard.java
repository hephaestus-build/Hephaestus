package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.UnsettledComments;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeGuard;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Refuses a purge while an answer in a conversation has no receipt, or while an attempt may write a comment now. Both
 * end by themselves. An unsettled comment that nobody writes any more only counts.
 */
@Component
@RequiredArgsConstructor
class UnresolvedCopyPurgeGuard implements WorkspacePurgeGuard, UnsettledComments {
    private final FeedbackCopyCleanupCustody custody;
    private final ObjectProvider<ActionExecutor> executor;

    @Override
    public Optional<String> reasonToWait(long workspaceId) {
        try {
            custody.requireNoneRunning(workspaceId);
            return Optional.empty();
        } catch (PersonDataCopyUnresolved refusal) {
            return Optional.of(Objects.requireNonNull(refusal.getReason()));
        }
    }

    @Override
    public void lookOnce(long workspaceId) {
        var checks = custody.checkNow(workspaceId, custody.unsettledComments(workspaceId));
        if (checks.isEmpty()) return;
        executor.ifAvailable(outbox -> outbox.runWaiting(workspaceId, checks));
    }

    @Override
    public int count(long workspaceId) {
        return custody.unsettledComments(workspaceId).size();
    }
}

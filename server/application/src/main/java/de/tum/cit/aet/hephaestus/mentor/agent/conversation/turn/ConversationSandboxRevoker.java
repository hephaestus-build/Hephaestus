package de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn;

import de.tum.cit.aet.hephaestus.agentruns.practices.spi.ConversationSandboxAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationAccess;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Revokes sandbox credentials in the transaction that changes what a workspace's turns may read. */
@Component
@RequiredArgsConstructor
public class ConversationSandboxRevoker {
    private final ConversationSandboxAccess sandboxes;
    private final ConversationAccess conversations;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void historyRemoved(ConversationLedgerEvents.ScopeChanged change) {
        sandboxes.revoke(
                change.workspaceId(),
                subjects(change.workspaceId(), change.accountId()).toList());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void contextChanged(ConversationLedgerEvents.ContextChanged change) {
        List<Long> accounts = change.accountIds();
        if (accounts == null) {
            sandboxes.revokeAll(change.workspaceId());
            return;
        }
        sandboxes.revoke(
                change.workspaceId(),
                accounts.stream()
                        .flatMap(account -> subjects(change.workspaceId(), account))
                        .toList());
    }

    private Stream<String> subjects(long workspaceId, long accountId) {
        return conversations.treeIds(workspaceId, accountId).stream().map(TurnRunsAdapter::subject);
    }
}

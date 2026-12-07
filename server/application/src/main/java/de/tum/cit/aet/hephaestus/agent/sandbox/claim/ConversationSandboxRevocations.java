package de.tum.cit.aet.hephaestus.agent.sandbox.claim;

import de.tum.cit.aet.hephaestus.agent.conversation.turn.TurnRunsAdapter;
import de.tum.cit.aet.hephaestus.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.conversation.spi.ConversationAccess;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Revokes sandbox credentials in the transaction that changes what a workspace's turns may read. */
@Component
public class ConversationSandboxRevocations {
    private final AgentSandboxRepository sandboxes;
    private final ConversationAccess conversations;
    private final TransactionTemplate transactions;
    private final @Nullable AgentSandboxes owners;

    public ConversationSandboxRevocations(
            AgentSandboxRepository sandboxes,
            ConversationAccess conversations,
            PlatformTransactionManager transactions,
            @Nullable AgentSandboxes owners) {
        this.sandboxes = sandboxes;
        this.conversations = conversations;
        this.transactions = new TransactionTemplate(transactions);
        this.owners = owners;
    }

    public Map<Long, Set<UUID>> snapshot(Set<Long> workspaceIds) {
        var copies = new HashMap<Long, Set<UUID>>();
        for (long workspace : workspaceIds)
            copies.put(
                    workspace,
                    sandboxes.findConversationCopies(workspace).stream()
                            .map(AgentSandboxRepository.SandboxRow::getId)
                            .collect(Collectors.toUnmodifiableSet()));
        return Map.copyOf(copies);
    }

    public void erase(Map<Long, Set<UUID>> frozenCopies) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Conversation copy erasure runs outside a content transaction");
        for (var workspace : frozenCopies.entrySet()) {
            var copies = new HashSet<>(workspace.getValue());
            sandboxes.findConversationCopies(workspace.getKey()).stream()
                    .map(AgentSandboxRepository.SandboxRow::getId)
                    .forEach(copies::add);
            if (copies.isEmpty()) continue;
            var owner = owners;
            if (owner == null) throw new IllegalStateException("Conversation sandbox deletion is unavailable");
            for (UUID copy : copies) owner.release(workspace.getKey(), copy);
        }
    }

    /** Whether a conversation turn's model request may go to its provider now. */
    public enum ModelCallAdmission {
        /** No eraser holds the context fence, and the run's sandbox is live. */
        ADMITTED,
        /** An erasure of what the workspace's turns read holds the context fence: the call may ask again. */
        BUSY,
        /** A change revoked the run's sandbox, though the attempt's lease still runs: the attempt has ended. */
        ENDED
    }

    /**
     * Decides a conversation turn's model request. The caller's transaction keeps the fence shared through the
     * handoff, so an erasure waits for it.
     */
    public ModelCallAdmission admitModelCall(long workspaceId, UUID runId) {
        if (!conversations.tryShareContext(workspaceId)) return ModelCallAdmission.BUSY;
        return sandboxes.servesRunLive(workspaceId, runId) ? ModelCallAdmission.ADMITTED : ModelCallAdmission.ENDED;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void historyRemoved(ConversationLedgerEvents.ScopeChanged change) {
        revokeTree(change.workspaceId(), conversations.treeIds(change.workspaceId(), change.accountId()));
    }

    @EventListener
    public void treeDeleting(ConversationLedgerEvents.TreeDeleting deletion) {
        revokeTree(deletion.workspaceId(), deletion.conversationIds());
    }

    private void revokeTree(long workspaceId, List<UUID> treeIds) {
        String[] subjects = treeIds.stream().map(TurnRunsAdapter::subject).toArray(String[]::new);
        if (subjects.length != 0) sandboxes.revokeConversationTree(workspaceId, subjects);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT, fallbackExecution = true)
    public void contextChanged(ConversationLedgerEvents.ContextChanged change) {
        List<Long> accounts = change.accountIds();
        if (accounts == null) {
            transactions.executeWithoutResult(status -> sandboxes.revokeConversations(change.workspaceId()));
            return;
        }
        String[] subjects = accounts.stream()
                .flatMap(account -> conversations.treeIds(change.workspaceId(), account).stream())
                .map(TurnRunsAdapter::subject)
                .toArray(String[]::new);
        if (subjects.length != 0)
            transactions.executeWithoutResult(
                    status -> sandboxes.revokeConversationTree(change.workspaceId(), subjects));
    }
}

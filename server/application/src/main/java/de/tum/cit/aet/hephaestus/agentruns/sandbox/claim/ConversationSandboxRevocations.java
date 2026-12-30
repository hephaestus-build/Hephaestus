package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.agentruns.spi.ConversationSandboxAccess;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The conversation sandboxes as their readers' access changes: what a change revokes, and what an erasure deletes. */
@Component
@NamedInterface(name = "sandbox", propagate = false)
public class ConversationSandboxRevocations implements ConversationSandboxAccess {
    private final AgentSandboxRepository sandboxes;
    private final ConversationContextShare context;
    private final TransactionTemplate transactions;

    public ConversationSandboxRevocations(
            AgentSandboxRepository sandboxes,
            ConversationContextShare context,
            PlatformTransactionManager transactions) {
        this.sandboxes = sandboxes;
        this.context = context;
        this.transactions = new TransactionTemplate(transactions);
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
            for (UUID copy : copies) transactions.executeWithoutResult(status -> delete(workspace.getKey(), copy));
        }
    }

    /** No server runs a sandbox. Only the rows of an earlier release are left. */
    private void delete(long workspaceId, UUID copy) {
        if (sandboxes.releaseCopy(copy, workspaceId).isPresent()) sandboxes.deleteGone(copy, workspaceId);
        else if (sandboxes.existsById(copy))
            throw new IllegalArgumentException("The sandbox does not belong to the copy's workspace");
    }

    /** Whether a conversation turn's model request may go to its provider now. */
    @NamedInterface(name = "sandbox", propagate = false)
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
        if (!context.tryShare(workspaceId)) return ModelCallAdmission.BUSY;
        return sandboxes.servesRunLive(workspaceId, runId) ? ModelCallAdmission.ADMITTED : ModelCallAdmission.ENDED;
    }

    @Override
    public void revokeAll(long workspaceId) {
        transactions.executeWithoutResult(status -> sandboxes.revokeConversations(workspaceId));
    }

    @Override
    public void revoke(long workspaceId, Collection<String> subjects) {
        if (subjects.isEmpty()) return;
        transactions.executeWithoutResult(
                status -> sandboxes.revokeConversationTree(workspaceId, subjects.toArray(String[]::new)));
    }
}

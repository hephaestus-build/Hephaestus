package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.event.AiChoiceChangedEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.ScmMirrorErasedEvent;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Tells every server, through the ledger notifications, that what a Hephaestus turn of the workspace may read changed, so
 * that it revokes the workspace's conversation sandboxes. Each listener runs in the transaction of the change, so servers hear
 * of it once it commits. An AI-choice change tells every workspace of the account. A person erasure tells them from its own step ({@code ConversationToolResultCopyPersonDataStore}).
 */
@Component
public class ConversationContextChanges {

    /** The most accounts that one notification names. */
    static final int MAX_ACCOUNTS = 100;

    private final ApplicationEventPublisher events;
    private final ConversationRepository conversations;

    private final EndedConnections endedConnections;

    public ConversationContextChanges(
            ApplicationEventPublisher events, ConversationRepository conversations, EndedConnections endedConnections) {
        this.endedConnections = endedConnections;
        this.events = events;
        this.conversations = conversations;
    }

    /**
     * The choice is the account's, so every workspace it is a member of is told, in id order: the revocation locks each
     * workspace's sandbox rows, as an erasure over the same workspaces does.
     */
    @EventListener
    public void aiChoiceChanged(AiChoiceChangedEvent change) {
        conversations.findMemberWorkspaceIds(change.accountId()).stream()
                .sorted()
                .forEach(this::changed);
    }

    @EventListener
    public void visibilityChanged(AgentContextChangedEvent change) {
        changed(change.workspaceId());
    }

    /** GitHub, GitLab, Slack or Outline: a running turn may hold what the connection made readable. */
    @EventListener
    public void connectionDeactivated(ConnectionLifecycleEvent.Deactivated change) {
        if (endedConnections.find(change).isPresent()) changed(change.workspaceId());
    }

    @EventListener
    public void monitoringChanged(RepositoryMonitoringChangedEvent change) {
        changed(change.workspaceId());
    }

    /** Also when the workspace kept the repository's work without a monitor, so that no monitoring change follows. */
    @EventListener
    public void repositoryWithdrawn(RepositoryWithdrawnFromWorkspaceEvent change) {
        changed(change.workspaceId());
    }

    @EventListener
    public void mirrorErased(ScmMirrorErasedEvent change) {
        changed(change.workspaceId());
    }

    public void changed(long workspaceId) {
        events.publishEvent(new ConversationLedgerEvents.ContextChanged(workspaceId));
    }

    /**
     * What these accounts' conversations may read changed. Above {@link #MAX_ACCOUNTS} accounts it tells the whole
     * workspace: the list travels in a notification, whose payload PostgreSQL limits.
     */
    public void changed(long workspaceId, Collection<Long> accountIds) {
        if (accountIds.isEmpty()) return;
        events.publishEvent(
                accountIds.size() > MAX_ACCOUNTS
                        ? new ConversationLedgerEvents.ContextChanged(workspaceId)
                        : new ConversationLedgerEvents.ContextChanged(
                                workspaceId, List.copyOf(Set.copyOf(accountIds))));
    }
}

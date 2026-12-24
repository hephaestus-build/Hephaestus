package de.tum.cit.aet.hephaestus.work.scm.github.events;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventHeaders;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** The handlers of the events are in every process, so this is too. */
@Component
@RequiredArgsConstructor
class StoredGitHubEvents implements GitHubWaitingEvents {
    private final WorkspaceLocks workspaces;
    private final TransactionTemplate transactions;
    private @Nullable StoredEvents inbox;

    /** Only a server handles provider events, so another process has no inbox. */
    @Autowired(required = false)
    void setInbox(StoredEvents events) {
        inbox = events;
    }

    @Override
    public void end(String item, EventAttempt deletion) {
        Long workspaceId = IntegrationDispatchScope.current()
                .map(IntegrationDispatchScope::workspaceId)
                .orElse(null);
        if (workspaceId == null) return;
        transactions.executeWithoutResult(status -> {
            // First the workspace, as a purge does. Otherwise each could wait for an event that the other holds.
            workspaces.holdForErasure(List.of(workspaceId));
            if (deletion.claim("github.end-waiting"))
                Objects.requireNonNull(inbox)
                        .endByHeader(workspaceId, IntegrationKind.GITHUB, GitHubEventHeaders.ITEMS, item);
        });
    }
}

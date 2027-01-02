package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.events;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubResource;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubWaitingEvents;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@RequiredArgsConstructor
class StoredGitHubEvents implements GitHubWaitingEvents {
    private final WorkspaceLocks workspaces;
    private final TransactionTemplate transactions;
    private @Nullable StoredEvents inbox;

    /** The handlers also exist in processes without a server inbox. */
    @Autowired(required = false)
    void setInbox(StoredEvents events) {
        inbox = events;
    }

    @Override
    public void end(Event delivery, GitHubResource item, EventSteps deletion) {
        Long workspaceId = delivery.workspaceId();
        if (workspaceId == null) return;
        transactions.executeWithoutResult(status -> {
            // First the workspace, as a purge does. Otherwise each could wait for an event that the other holds.
            workspaces.holdForErasure(List.of(workspaceId));
            if (deletion.claim("github.end-waiting"))
                Objects.requireNonNull(inbox).endAbout(workspaceId, IntegrationKind.GITHUB, null, item.key());
        });
    }
}

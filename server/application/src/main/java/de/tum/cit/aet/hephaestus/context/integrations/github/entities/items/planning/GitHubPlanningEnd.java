package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * No other connection reads these copies, and a new connection reads its own. So they also go with an end that no
 * erasure of the data follows. An erasure finds what Hephaestus derived from the items through these rows.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubPlanningEnd {
    private final EndedConnections connections;
    private final GitHubPlanningRepository copies;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onDeactivated(ConnectionLifecycleEvent.Deactivated ended) {
        if (!IntegrationKind.GITHUB.equals(ended.kind())
                || connections
                        .find(ended)
                        .filter(connection -> connection.eraseAfter() == null)
                        .isEmpty()) return;
        copies.withdrawAll(new WorkspaceConnectionRef(ended.kind(), ended.workspaceId(), null, ended.connectionId()));
    }
}

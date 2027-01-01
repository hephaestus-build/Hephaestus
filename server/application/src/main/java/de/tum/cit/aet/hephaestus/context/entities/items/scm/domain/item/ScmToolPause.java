package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The pause of the source connection, for an item of a repository. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmToolPause {
    private final SyncConnections connections;

    public boolean paused(ItemRef item) {
        Long connection = item.connectionId();
        return connection != null
                && ScmItemEvents.ALL.contains(item.kind())
                && connections.providerSuspended(item.workspaceId(), connection);
    }
}

package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemToolPause;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The pause of the source connection, for an item of a repository. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ScmToolPause implements ItemToolPause {
    private final ActiveConnections connections;

    @Override
    public boolean paused(ItemRef item) {
        return ScmItemEvents.ALL.contains(item.kind()) && connections.providerSuspended(item.workspaceId());
    }
}

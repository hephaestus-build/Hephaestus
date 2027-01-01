package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** A path can be reused after a rename. A stored link or a verified native root must identify the organization. */
@Component
@RequiredArgsConstructor
class OrganizationConnections {
    private final ActiveConnections sources;
    private final GitProviderRegistry providers;
    private final WorkspaceRoots.Organizations links;

    boolean matches(ProviderSync sync, ConnectionFencingToken grant, Organization organization) {
        var source = sources.findActive(sync.workspaceId(), grant.connectionId())
                .filter(active -> active.fencingToken().equals(grant))
                .orElse(null);
        if (source == null
                || providers
                        .findServerId(source.kind().name(), source.serverUrl())
                        .filter(organization.getServerId()::equals)
                        .isEmpty()) return false;
        Long linked =
                links.organizationOf(sync.workspaceId(), grant.connectionId()).orElse(null);
        if (linked != null && !linked.equals(organization.getId())) return false;
        Long root = source.accountId();
        if (root != null && !Objects.equals(root, organization.getNativeId())) return false;
        return linked != null || root != null;
    }
}

package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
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
                        .findProviderId(source.kind().name(), source.serverUrl())
                        .filter(organization.getProviderId()::equals)
                        .isEmpty()) return false;
        Long linked =
                links.organizationOf(sync.workspaceId(), grant.connectionId()).orElse(null);
        if (linked != null && !linked.equals(organization.getId())) return false;
        Long root = source.accountId();
        Long group = GroupFacts.groupOf(source).orElse(null);
        if (root != null && !Objects.equals(root, organization.getNativeId())) return false;
        if (group != null && !Objects.equals(group, organization.getNativeId())) return false;
        return linked != null || root != null || group != null;
    }
}

package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.project.adapter.HostPairingPersonDataCatalog;
import de.tum.cit.aet.hephaestus.workspaces.project.adapter.ProjectTeamPersonDataCatalog;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class WorkspacesDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ObjectMapper mapper;
    private final AccountMembershipQuery memberships;

    WorkspacesDataOwner(
            ObjectMapper mapper,
            WorkspacePersonDataCatalog workspace,
            HostPairingPersonDataCatalog hostPairing,
            ProjectTeamPersonDataCatalog projectTeam,
            AccountMembershipQuery memberships) {
        local = OwnedStores.of(workspace, hostPairing, projectTeam);
        this.mapper = mapper;
        this.memberships = memberships;
    }

    @Override
    public Set<String> stores() {
        return local.names();
    }

    @Override
    public Owner owner() {
        return Owner.WORKSPACES;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (!(request instanceof Current current)) return local.records((Frozen) request);
        var rows = memberships.membershipsForAccount(current.accountId()).stream()
                .map(m -> new Membership(
                        m.workspaceSlug(), m.workspaceName(), m.role().name()))
                .toList();
        return List.of(new Section(PortableField.WORKSPACE_MEMBERSHIPS, mapper.valueToTree(rows)));
    }

    private record Membership(String slug, String name, String role) {}
}

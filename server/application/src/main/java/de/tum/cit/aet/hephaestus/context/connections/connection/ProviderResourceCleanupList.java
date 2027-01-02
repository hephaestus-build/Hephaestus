package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanupAdminService;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView.Owner;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView.WithOwners;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The unfinished provider removals that an admin reads, each with whether an active connection already holds a
 * replacement. A removal does not know that itself.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ProviderResourceCleanupList {
    private final ProviderResourceCleanupAdminService cleanups;
    private final ConnectionRepository connections;
    private final ConnectionsOfOrganization organization;
    private final ConnectionResources resources;
    private final IntegrationCatalog tools;
    private final Workspaces workspaces;

    /** What an active connection holds now, except what only its credential names. */
    private record Held(WorkspaceConfigRow connection, List<ProviderResource> resources) {}

    @Transactional(readOnly = true)
    public OffsetPageDTO<ProviderResourceCleanupDTO> ofConnection(
            long workspaceId, long connectionId, int page, int size) {
        var removals = cleanups.ofConnection(workspaceId, connectionId, page, size);
        var held = held(List.of(workspaceId), removals);
        var release = SecurityUtils.isSuperAdmin()
                ? ProviderResourceCleanupRelease.AVAILABLE
                : ProviderResourceCleanupRelease.INSTANCE_ADMIN_ONLY;
        return OffsetPageDTO.from(removals.map(removal -> ProviderResourceCleanupDTO.from(
                removal, List.of(), replacementInUse(removal, List.of(workspaceId), held), release)));
    }

    /** It visits the workspaces of the owners, each with its own binding. */
    @RequireInstanceAdmin
    public OffsetPageDTO<ProviderResourceCleanupDTO> ofInstance(int page, int size) {
        var removals = cleanups.ofInstance(page, size);
        var workspaceIds = removals.stream()
                .flatMap(listed -> listed.owners().stream())
                .map(Owner::workspaceId)
                .distinct()
                .toList();
        var owningWorkspaces = workspaces.findAll(workspaceIds);
        var held = held(workspaceIds, removals.map(WithOwners::removal));
        return OffsetPageDTO.from(removals.map(listed -> {
            var removal = listed.removal();
            var owners = listed.owners();
            return ProviderResourceCleanupDTO.from(
                    removal,
                    owners.stream()
                            .map(owner -> new ProviderResourceCleanupDTO.OwnerDTO(
                                    owner.connectionId(),
                                    Objects.requireNonNull(owningWorkspaces.get(owner.workspaceId()))
                                            .slug()))
                            .toList(),
                    replacementInUse(
                            removal, owners.stream().map(Owner::workspaceId).toList(), held),
                    owners.isEmpty()
                            ? ProviderResourceCleanupRelease.AVAILABLE
                            : ProviderResourceCleanupRelease.AT_CONNECTION);
        }));
    }

    /** Read once for a page: one connection can replace several resources. */
    private List<Held> held(Collection<Long> workspaceIds, Page<ProviderResourceOperationView> removals) {
        var kinds = removals.stream()
                .map(ProviderResourceOperationView::kind)
                .filter(tools.readableKinds()::contains)
                .collect(Collectors.toSet());
        return organization.collect(
                workspaceIds,
                workspace -> connections.findActiveWorkspaceConfigs(workspace, kinds).stream()
                        .map(connection -> new Held(connection, resources.current(connection)))
                        .toList());
    }

    private boolean replacementInUse(
            ProviderResourceOperationView removal, Collection<Long> workspaceIds, List<Held> held) {
        return held.stream()
                .filter(active -> workspaceIds.contains(active.connection().workspaceId()))
                .filter(active -> active.connection().kind().equals(removal.kind()))
                .anyMatch(active -> resources.replaces(active.resources(), removal.resource()));
    }
}

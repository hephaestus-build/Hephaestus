package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceCleanupDTO;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceCleanupRelease;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperation.State;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationOwnerRepository;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationOwnerRepository.OwnerRow;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationRepository;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationView;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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
    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository owners;
    private final ConnectionRepository connections;
    private final ConnectionResources resources;
    private final WorkspaceSummaryQuery workspaces;

    /** What an active connection holds now, except what only its credential names. */
    private record Held(WorkspaceConfigRow connection, List<Resource> resources) {}

    @Transactional(readOnly = true)
    public OffsetPageDTO<ProviderResourceCleanupDTO> ofConnection(
            long workspaceId, long connectionId, int page, int size) {
        var removals = owners.readForConnection(workspaceId, connectionId, PageRequest.of(page, size, Sort.by("id")));
        var held = held(List.of(workspaceId), removals);
        var release = SecurityUtils.isSuperAdmin()
                ? ProviderResourceCleanupRelease.AVAILABLE
                : ProviderResourceCleanupRelease.INSTANCE_ADMIN_ONLY;
        return OffsetPageDTO.from(removals.map(removal -> ProviderResourceCleanupDTO.from(
                removal,
                List.of(),
                replacementInUse(removal, List.of(workspaceId), held),
                release(removal.state(), release))));
    }

    /** It reads the webhooks of several workspaces, each in its own transaction, so it has none itself. */
    @RequireInstanceAdmin
    @WorkspaceAgnostic("Instance admins can see every unresolved fence, including orphan identities")
    public OffsetPageDTO<ProviderResourceCleanupDTO> ofInstance(int page, int size) {
        var removals = operations.readPage(PageRequest.of(page, size, Sort.by("createdAt", "id")));
        var holding = owners
                .readOwners(
                        removals.stream().map(ProviderResourceOperationView::id).toList())
                .stream()
                .collect(Collectors.groupingBy(OwnerRow::operationId));
        var workspaceIds = holding.values().stream()
                .flatMap(List::stream)
                .map(OwnerRow::workspaceId)
                .distinct()
                .toList();
        var owningWorkspaces = workspaces.findAllByIds(workspaceIds);
        var held = held(workspaceIds, removals);
        return OffsetPageDTO.from(removals.map(removal -> {
            var ofRemoval = holding.getOrDefault(removal.id(), List.of());
            return ProviderResourceCleanupDTO.from(
                    removal,
                    ofRemoval.stream()
                            .map(owner -> new ProviderResourceCleanupDTO.OwnerDTO(
                                    owner.connectionId(),
                                    Objects.requireNonNull(owningWorkspaces.get(owner.workspaceId()))
                                            .slug()))
                            .toList(),
                    replacementInUse(
                            removal,
                            ofRemoval.stream().map(OwnerRow::workspaceId).toList(),
                            held),
                    release(
                            removal.state(),
                            ofRemoval.isEmpty()
                                    ? ProviderResourceCleanupRelease.AVAILABLE
                                    : ProviderResourceCleanupRelease.AT_CONNECTION));
        }));
    }

    /** Read once for a page: one connection can replace several resources. */
    private List<Held> held(Collection<Long> workspaceIds, Page<ProviderResourceOperationView> removals) {
        var kinds = removals.stream().map(ProviderResourceOperationView::kind).collect(Collectors.toSet());
        return connections.findActiveWorkspaceConfigs(workspaceIds).stream()
                .filter(connection -> kinds.contains(connection.kind()))
                .map(connection -> new Held(connection, resources.current(connection)))
                .toList();
    }

    private boolean replacementInUse(
            ProviderResourceOperationView removal, Collection<Long> workspaceIds, List<Held> held) {
        return held.stream()
                .filter(active -> workspaceIds.contains(active.connection().workspaceId()))
                .filter(active -> active.connection().kind() == removal.kind())
                .anyMatch(active -> resources.replaces(active.resources(), removal.resource()));
    }

    private static ProviderResourceCleanupRelease release(State state, ProviderResourceCleanupRelease onceRegistered) {
        return state == State.REGISTERING ? ProviderResourceCleanupRelease.REGISTERING : onceRegistered;
    }
}

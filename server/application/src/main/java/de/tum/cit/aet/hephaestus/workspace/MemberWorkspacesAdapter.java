package de.tum.cit.aet.hephaestus.workspace;

import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionMetadataQuery;
import de.tum.cit.aet.hephaestus.workspace.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.spi.MemberWorkspaces;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Three reads in all, whatever the number of memberships: the account's own membership rows, the workspaces they name
 * and the active connections of those workspaces. No query reads another account's rows or any workspace's content.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
class MemberWorkspacesAdapter implements MemberWorkspaces {

    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;
    private final ConnectionMetadataQuery connectionMetadata;

    @Override
    public List<WorkspaceContext> activeScmWorkspaces(long accountId) {
        Map<Long, Membership.WorkspaceRole> roles = memberships.findById_AccountId(accountId).stream()
                .filter(member -> member.getLeftAt() == null)
                .collect(Collectors.toMap(
                        member -> Objects.requireNonNull(member.getId().getWorkspaceId()),
                        Membership::getRole,
                        (first, second) -> first));
        if (roles.isEmpty()) {
            return List.of();
        }
        List<Workspace> active = workspaces.findAllById(roles.keySet()).stream()
                .filter(workspace -> workspace.getStatus() == WorkspaceStatus.ACTIVE && !workspace.isPersonal())
                .toList();
        Set<Long> withScm = ConnectionMetadataQuery.providerKinds(connectionMetadata.findActiveConnections(
                        active.stream().map(Workspace::getId).toList()))
                .keySet();
        return active.stream()
                .filter(workspace -> withScm.contains(workspace.getId()))
                .sorted(Comparator.comparing(Workspace::getDisplayName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Workspace::getWorkspaceSlug, String.CASE_INSENSITIVE_ORDER))
                .map(workspace -> WorkspaceContext.fromWorkspace(workspace, Set.of(roles.get(workspace.getId())), null))
                .toList();
    }
}

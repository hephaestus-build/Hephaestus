package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberWorkspaces;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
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
    private final ConnectedProvider provider;

    @Override
    public List<WorkspaceContext> activeScmWorkspaces(long accountId) {
        Map<Long, Membership> rows = memberships.findById_AccountId(accountId).stream()
                .collect(Collectors.toMap(
                        row -> Objects.requireNonNull(row.getId().getWorkspaceId()), Function.identity()));
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Admitted> admitted = workspaces.findAllById(rows.keySet()).stream()
                .flatMap(workspace ->
                        WorkspaceAdmission.teamRole(workspace, Objects.requireNonNull(rows.get(workspace.getId())))
                                .stream()
                                .map(role -> new Admitted(workspace, role)))
                .toList();
        Set<Long> withScm =
                provider
                        .findAll(admitted.stream()
                                .map(entry -> entry.workspace().getId())
                                .toList())
                        .entrySet()
                        .stream()
                        .filter(listing -> !listing.getValue().scmKinds().isEmpty())
                        .map(Map.Entry::getKey)
                        .collect(Collectors.toSet());
        return admitted.stream()
                .filter(entry -> withScm.contains(entry.workspace().getId()))
                .sorted(Comparator.comparing(
                                (Admitted entry) -> entry.workspace().getDisplayName(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(entry -> entry.workspace().getWorkspaceSlug(), String.CASE_INSENSITIVE_ORDER))
                .map(entry -> WorkspaceContext.fromWorkspace(entry.workspace(), Set.of(entry.role()), null))
                .toList();
    }

    private record Admitted(Workspace workspace, Membership.WorkspaceRole role) {}
}

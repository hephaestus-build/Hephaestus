package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class ConnectionPeopleAdapter implements ConnectionPeople {
    private final ConnectionMemberRepository members;
    private final OwnerScope owners;
    private final ConnectionsOfOrganization organization;

    @Override
    public Choice choice(long workspaceId) {
        // A new workspace asks about its first owner before anything binds it.
        var choices = OrganizationJobs.currentWorkspace().equals(Optional.of(workspaceId))
                ? members.findChoices(workspaceId)
                : organization.in(workspaceId, () -> members.findChoices(workspaceId));
        return new Choice(
                choices.stream()
                        .filter(ConnectionMemberRepository.Choice::peopleCanJoin)
                        .map(ConnectionMemberRepository.Choice::connectionId)
                        .collect(Collectors.toUnmodifiableSet()),
                choices.stream()
                        .filter(ConnectionMemberRepository.Choice::setsRoles)
                        .map(ConnectionMemberRepository.Choice::connectionId)
                        .findFirst()
                        .orElse(null));
    }

    @Override
    public Map<Long, Long> roleConnections(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return Map.of();
        return organization.collect(workspaceIds, members::findChoices).stream()
                .filter(ConnectionMemberRepository.Choice::setsRoles)
                .collect(Collectors.toUnmodifiableMap(
                        ConnectionMemberRepository.Choice::workspaceId,
                        ConnectionMemberRepository.Choice::connectionId));
    }

    @Override
    public Optional<Long> workspaceToJoin(long connectionId) {
        return members.findWorkspaceToJoin(connectionId);
    }

    @Override
    public void letJoin(long workspaceId, long connectionId, boolean join) {
        requireStored(workspaceId, connectionId, members.letJoin(workspaceId, connectionId, join));
    }

    @Override
    public void setRoles(long workspaceId, long connectionId) {
        letJoin(workspaceId, connectionId, true);
        requireStored(workspaceId, connectionId, members.setRoles(workspaceId, connectionId));
    }

    private static void requireStored(long workspaceId, long connectionId, int rows) {
        if (rows == 0)
            throw new IllegalStateException("Workspace " + workspaceId + " has no connection " + connectionId);
    }

    @Override
    public List<Long> requiredLinks(long workspaceId) {
        return members.findRequiredLinks(workspaceId);
    }

    @Override
    public boolean requireLinks(long workspaceId, Collection<Long> connectionIds) {
        return members.requireLinks(workspaceId, connectionIds.toArray(Long[]::new)) > 0;
    }

    @Override
    public void forget(long workspaceId) {
        members.forget(workspaceId);
    }

    @Override
    public Listed listed(long workspaceId, long connectionId) {
        var here = new HashSet<Long>();
        var elsewhere = new HashSet<Long>();
        owners.inWorkspaceJob(workspaceId, () -> {
            for (var row : members.findListings(workspaceId, connectionId)) {
                if (row.here()) here.add(row.accountId());
                if (row.elsewhere()) elsewhere.add(row.accountId());
            }
        });
        return new Listed(here, elsewhere);
    }

    @Override
    public void list(long workspaceId, long connectionId, Collection<Long> accountIds) {
        if (!accountIds.isEmpty())
            owners.inWorkspaceJob(
                    workspaceId, () -> members.list(workspaceId, connectionId, accountIds.toArray(Long[]::new)));
    }

    @Override
    public void unlist(long workspaceId, long connectionId, Collection<Long> accountIds) {
        if (!accountIds.isEmpty())
            owners.inWorkspaceJob(
                    workspaceId, () -> members.unlist(workspaceId, connectionId, accountIds.toArray(Long[]::new)));
    }

    @Override
    public void replace(long workspaceId, long earlier, long now) {
        if (choice(workspaceId).letsJoin(earlier)) {
            letJoin(workspaceId, earlier, false);
            letJoin(workspaceId, now, true);
        }
        owners.inWorkspaceJob(workspaceId, () -> {
            members.copyList(workspaceId, earlier, now);
            members.deleteList(workspaceId, earlier);
        });
    }

    @Override
    public void absorb(long workspaceId, long targetAccountId, long sourceAccountId) {
        owners.inWorkspaceJob(workspaceId, () -> members.absorb(workspaceId, targetAccountId, sourceAccountId));
    }
}

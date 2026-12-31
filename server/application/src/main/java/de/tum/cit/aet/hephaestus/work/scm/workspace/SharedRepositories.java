package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository.SharedRow;
import de.tum.cit.aet.hephaestus.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The repositories that several connections of a workspace reach, and which connection reviews and writes there. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SharedRepositories {
    /**
     * @param actingConnectionId the connection that Hephaestus uses for reviews and for what it writes
     * @param chosen whether an admin chose that connection; otherwise it is the one that was connected first
     * @param connectionIds the active connections that reach the repository, oldest first
     */
    public record SharedRepository(
            long repositoryId,
            String nameWithOwner,
            long actingConnectionId,
            boolean chosen,
            List<Long> connectionIds) {}

    private final RepositoryToMonitorRepository monitors;
    private final WorkspaceQueries workspaces;
    private final MemberLocks admins;
    private final AuditLog audit;

    @Transactional(readOnly = true)
    public List<SharedRepository> list(long workspaceId) {
        return shared(workspaceId);
    }

    private List<SharedRepository> shared(long workspaceId) {
        return monitors.findShared(workspaceId).stream()
                .collect(Collectors.groupingBy(SharedRow::getRepositoryId, LinkedHashMap::new, Collectors.toList()))
                .values()
                .stream()
                .map(SharedRepositories::shared)
                .toList();
    }

    /** A review that started keeps its connection. A review is admitted under the same workspace row. */
    @Transactional
    public SharedRepository choose(
            long workspaceId, long repositoryId, @Nullable Long connectionId, long adminAccountId) {
        if (workspaces.findByIdForUpdate(workspaceId).isEmpty())
            throw new EntityNotFoundException("Workspace", workspaceId);
        if (!admins.holdAdmin(workspaceId, adminAccountId))
            throw new AccessForbiddenException(
                    "You can no longer manage this workspace, so Hephaestus changed nothing.");
        var before = find(workspaceId, repositoryId);
        if (connectionId != null && !before.connectionIds().contains(connectionId))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This connection does not reach the repository now. Choose another one.");
        Long chosen = before.chosen() ? before.actingConnectionId() : null;
        if (Objects.equals(chosen, connectionId)) return before;
        monitors.clearChosenToAct(workspaceId, repositoryId);
        if (connectionId != null) monitors.chooseToAct(workspaceId, repositoryId, connectionId);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.REPOSITORY_CONNECTION,
                repositoryId,
                workspaceId,
                new RepositoryConnectionSnapshot(chosen),
                new RepositoryConnectionSnapshot(connectionId)));
        return find(workspaceId, repositoryId);
    }

    private SharedRepository find(long workspaceId, long repositoryId) {
        return shared(workspaceId).stream()
                .filter(repository -> repository.repositoryId() == repositoryId)
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Shared repository", repositoryId));
    }

    private static SharedRepository shared(List<SharedRow> rows) {
        var acting = rows.getFirst();
        return new SharedRepository(
                acting.getRepositoryId(),
                acting.getNameWithOwner(),
                acting.getConnectionId(),
                acting.getChosen(),
                rows.stream().map(SharedRow::getConnectionId).sorted().toList());
    }
}

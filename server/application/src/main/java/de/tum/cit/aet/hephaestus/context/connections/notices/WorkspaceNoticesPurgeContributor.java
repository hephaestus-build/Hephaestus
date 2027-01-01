package de.tum.cit.aet.hephaestus.context.connections.notices;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemQuery.Report;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceBoundPurge;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class WorkspaceNoticesPurgeContributor implements WorkspaceBoundPurge {
    private final NoticeRepository notices;
    private final OwnerScope owners;
    private final ConnectionProblemQuery problems;

    @Transactional(readOnly = true)
    public List<WorkspaceNoticeDTO> list(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        var rows = notices.list(workspaceId);
        Map<Long, Map<Report, String>> repairs =
                rows.stream().anyMatch(row -> row.closedAt() == null) ? problems.repairs(workspaceId) : Map.of();
        return rows.stream()
                .map(row -> new WorkspaceNoticeDTO(
                        IntegrationKind.fromName(row.tool()),
                        row.cause(),
                        row.action(),
                        row.openedAt(),
                        row.closedAt(),
                        row.closedAt() == null
                                ? repairs.getOrDefault(row.connectionId(), Map.of())
                                        .get(row.repairKey())
                                : null))
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteBoundRows(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        notices.purge(workspaceId);
    }
}

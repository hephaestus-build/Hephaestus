package de.tum.cit.aet.hephaestus.delivery.notices;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkspaceNotices;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceBoundPurge;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class WorkspaceNoticesPurgeContributor implements WorkspaceBoundPurge, WorkspaceNotices {
    private final NoticeRepository notices;
    private final OwnerScope owners;

    @Override
    @Transactional(readOnly = true)
    public List<WorkspaceNoticeDTO> list(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        return notices.list(workspaceId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteBoundRows(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        notices.purge(workspaceId);
    }
}

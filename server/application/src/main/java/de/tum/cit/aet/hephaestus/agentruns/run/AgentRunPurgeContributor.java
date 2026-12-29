package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Deletes a purged workspace's runs. */
@Component
@RequiredArgsConstructor
class AgentRunPurgeContributor implements WorkspacePurgeContributor {
    private final AgentRuns runs;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        runs.deleteWorkspace(workspaceId);
    }

    /** After the domain rows that point to the runs, such as conversation turns and review jobs. */
    @Override
    public int getOrder() {
        return -52;
    }
}

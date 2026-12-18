package de.tum.cit.aet.hephaestus.agent.run;

import de.tum.cit.aet.hephaestus.workspace.spi.WorkspacePurgeContributor;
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

    /** After the domain rows that point to the runs: the turns at -60 and the review jobs at -53. */
    @Override
    public int getOrder() {
        return -52;
    }
}

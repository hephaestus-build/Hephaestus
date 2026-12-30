package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Deletes the workspace's sandbox rows so their tokens stop working when the purge commits. */
@Component
@RequiredArgsConstructor
class AgentSandboxPurgeContributor implements WorkspacePurgeContributor {

    private final AgentSandboxRepository sandboxes;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        sandboxes.deleteAllByWorkspaceId(workspaceId);
    }

    @Override
    public int getOrder() {
        return -50;
    }
}

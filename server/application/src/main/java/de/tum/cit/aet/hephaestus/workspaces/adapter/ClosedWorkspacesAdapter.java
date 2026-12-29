package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.ClosedWorkspaces;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ClosedWorkspacesAdapter implements ClosedWorkspaces {
    private final WorkspaceRepository workspaces;

    @Override
    public List<Undecided> undecided() {
        return workspaces.findClosedUndecided();
    }
}

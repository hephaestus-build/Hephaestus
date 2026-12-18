package de.tum.cit.aet.hephaestus.architecture.verticalfixture.accounts;

import de.tum.cit.aet.hephaestus.architecture.verticalfixture.workspaces.Workspace;

public interface ReverseLookup {
    Workspace workspace();

    void accept(Workspace workspace);
}

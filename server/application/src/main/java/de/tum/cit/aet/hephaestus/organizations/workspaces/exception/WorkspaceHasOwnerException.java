package de.tum.cit.aet.hephaestus.organizations.workspaces.exception;

import java.io.Serial;

/** An instance admin appoints an owner only where the workspace has none: its owners decide the rest. */
public class WorkspaceHasOwnerException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public WorkspaceHasOwnerException(String workspaceName) {
        super(workspaceName + " has an owner. Its owners decide who else becomes an owner.");
    }
}

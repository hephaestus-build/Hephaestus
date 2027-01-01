package de.tum.cit.aet.hephaestus.organizations.workspaces.exception;

import java.io.Serial;

public class LastOwnerRemovalException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * A change would leave the workspace without an owner whose account is active: removing, demoting or the leave of
     * the last one. Every path says the same, under the problem type {@code workspace-owner-required}.
     */
    public LastOwnerRemovalException(String workspaceName) {
        super(
                workspaceName
                        + " needs an owner who can sign in. Make another member who has signed in an owner first, or delete the workspace.");
    }
}

package de.tum.cit.aet.hephaestus.organizations.workspaces.exception;

public class InvalidWorkspaceSlugException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidWorkspaceSlugException(String slug) {
        super("The workspace slug is not valid: " + slug);
    }
}

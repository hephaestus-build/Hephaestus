package de.tum.cit.aet.hephaestus.workspace.context;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;

/**
 * The answer to a workspace that the caller may not see, which is the answer to one that does not exist. A route that a
 * person who is not a member reaches answers each refusal with it, so the route tells nothing about which workspaces
 * exist.
 */
public final class WorkspaceNotFound {

    static final String TITLE = "Resource not found";

    private WorkspaceNotFound() {}

    static String detail(String slug) {
        return "We could not find the workspace “" + slug + "”. Check the address, or choose another workspace.";
    }

    /** The exception that the advice renders as the filter's answer: the same title and the same detail. */
    public static EntityNotFoundException of(String slug) {
        return new EntityNotFoundException(detail(slug));
    }
}

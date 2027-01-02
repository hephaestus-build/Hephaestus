package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

/** Where a workspace is in the web app. */
public interface WorkspaceAddress {
    /**
     * The complete address of the start page of the workspace, without a slash at its end. It is never empty: the server
     * does not start without a valid address of the web app ({@code ApplicationProperties}).
     */
    String of(String workspaceSlug);
}

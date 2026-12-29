package de.tum.cit.aet.hephaestus.workspaces.contract;

/** Where a workspace is in the web app. */
public interface WorkspaceAddress {
    /** The address of the start page of the workspace, without a slash at its end. */
    String of(String workspaceSlug);
}

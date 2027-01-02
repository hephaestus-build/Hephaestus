package de.tum.cit.aet.hephaestus.testconfig;

/**
 * A direct service test with one workspace supplies its caller's workspace after setup.
 * FirstOrganization binds it only for the test method. Tests with two workspaces select each explicitly.
 */
public interface ServiceWorkspace {
    long serviceWorkspaceId();

    /** A nested class with two workspaces. It selects each explicitly, not the workspace of the class around it. */
    interface SelectedByTest {}
}

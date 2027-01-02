package de.tum.cit.aet.hephaestus.organizations.workspaces.metrics;

public final class WorkspaceMetrics {

    /**
     * How long the closed or deleted workspace that has waited longest for its erasure has waited: from its passed erasure
     * date, or from the time when its owner deleted it.
     */
    public static final String WORKSPACE_ERASURE_OVERDUE = "workspace.erasure.overdue.seconds";

    /** Closed workspaces without an erasure date that no owner can be told about. */
    public static final String WORKSPACE_CLOSED_OWNERS_UNREACHABLE = "workspace.closed.owners.unreachable";

    /** Team workspaces, closed ones left out, that no active account owns. */
    public static final String WORKSPACE_OWNERLESS = "workspace.ownerless";

    private WorkspaceMetrics() {}
}

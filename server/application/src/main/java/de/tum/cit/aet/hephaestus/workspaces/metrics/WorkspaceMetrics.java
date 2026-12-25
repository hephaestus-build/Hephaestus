package de.tum.cit.aet.hephaestus.workspaces.metrics;

public final class WorkspaceMetrics {

    public static final String WORKSPACE_SYNC_PAUSED = "workspace.sync.paused";

    /** Monitored repositories by visibility class, proof state and proof reason. */
    public static final String MONITORED_REPOSITORY_READERS = "monitored.repository.readers";

    /**
     * How long the monitored repository whose proof has waited longest has waited: for a listing or a public answer
     * that is still pending, or for the renewal of a proven one.
     */
    public static final String MONITORED_REPOSITORY_READERS_WAITING = "monitored.repository.readers.waiting.seconds";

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

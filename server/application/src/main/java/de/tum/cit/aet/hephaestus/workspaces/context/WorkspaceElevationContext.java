package de.tum.cit.aet.hephaestus.workspaces.context;

/**
 * The workspace, if any, that the current request reached through instance-admin elevation rather
 * than through membership. {@code WorkspaceContextFilter} sets it on the elevated branch and clears
 * it in the same {@code finally} block that clears the workspace context. A route that only an
 * instance admin may call, such as the appointment of a workspace owner, sets it too: its change
 * rests on that authority even when the instance admin is also a member.
 *
 * <p>Both audit ledgers read the answer from here through {@code ElevatedAccess}. The producer
 * of an audit entry cannot supply its own flag.
 *
 * <p>A plain (non-inheritable) {@code ThreadLocal} on purpose: elevation is a property of one
 * request, so a task handed to an executor must start unelevated. An {@code InheritableThreadLocal}
 * would let a background thread spawned mid-request keep writing "elevated" rows long after the
 * request that earned it ended.
 */
public final class WorkspaceElevationContext {

    private static final ThreadLocal<Long> ELEVATED_WORKSPACE = new ThreadLocal<>();

    private WorkspaceElevationContext() {}

    /** Marks this request as having reached {@code workspaceId} by instance-admin elevation. */
    public static void set(long workspaceId) {
        ELEVATED_WORKSPACE.set(workspaceId);
    }

    /** A request can also change a different workspace, which must not inherit the elevation. */
    public static boolean isElevated(long workspaceId) {
        Long elevated = ELEVATED_WORKSPACE.get();
        return elevated != null && elevated == workspaceId;
    }

    static void clear() {
        ELEVATED_WORKSPACE.remove();
    }
}

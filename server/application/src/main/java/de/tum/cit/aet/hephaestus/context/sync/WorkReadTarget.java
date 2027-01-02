package de.tum.cit.aet.hephaestus.context.sync;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Nested reads stay on the connection of the capture, delivery or job. */
public final class WorkReadTarget {
    private record Target(long workspaceId, long connectionId) {}

    private static final ScopedValue<Target> BOUND = ScopedValue.newInstance();

    private WorkReadTarget() {}

    public static <T> T withConnection(long workspaceId, long connectionId, Supplier<T> body) {
        requireTarget(workspaceId, connectionId);
        return ScopedValue.where(BOUND, new Target(workspaceId, connectionId)).call(body::get);
    }

    private static @Nullable Target current() {
        if (BOUND.isBound()) return BOUND.get();
        return SyncRunFence.current()
                .map(run -> new Target(run.workspaceId(), run.connectionId()))
                .orElse(null);
    }

    /** A delivery and a sync can each confirm only their own copy of a shared repository. */
    public static boolean includes(long workspaceId, long connectionId) {
        var target = current();
        return target == null || (target.workspaceId() == workspaceId && target.connectionId() == connectionId);
    }

    public static @Nullable Long connectionId(long workspaceId) {
        var target = current();
        if (target == null) return null;
        if (target.workspaceId() != workspaceId) throw new ConnectionEndedException(workspaceId);
        return target.connectionId();
    }

    public static void requireTarget(long workspaceId, long connectionId) {
        if (!includes(workspaceId, connectionId)) throw new ConnectionEndedException(workspaceId);
    }
}

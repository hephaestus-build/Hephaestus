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

    public static @Nullable Long connectionId(long workspaceId) {
        if (BOUND.isBound()) {
            var target = BOUND.get();
            if (target.workspaceId() != workspaceId) throw new ConnectionEndedException(workspaceId);
            return target.connectionId();
        }
        var run = SyncRunFence.current().orElse(null);
        if (run == null) return null;
        if (run.workspaceId() != workspaceId) throw new ConnectionEndedException(workspaceId);
        return run.connectionId();
    }

    public static void requireTarget(long workspaceId, long connectionId) {
        Long target = connectionId(workspaceId);
        if (target != null && target != connectionId) throw new ConnectionEndedException(workspaceId);
    }
}

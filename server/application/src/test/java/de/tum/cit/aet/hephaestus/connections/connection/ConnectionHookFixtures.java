package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Hook;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionTemplate;

/** Hooks for a test that starts from a connection which already holds them. */
public final class ConnectionHookFixtures {
    private ConnectionHookFixtures() {}

    public static HookSet groupHook(long nativeId, @Nullable String ownershipHash) {
        return HookSet.group(
                UUID.randomUUID(), new Hook(UUID.randomUUID(), null, Long.toString(nativeId), ownershipHash));
    }

    /** One hook on each project, with the native id {@code hookIds[i]} on {@code projects[i]}. */
    public static HookSet projectHooks(String ownershipHash, long[] projects, long[] hookIds) {
        return HookSet.projects(
                UUID.randomUUID(),
                LongStream.range(0, projects.length)
                        .mapToObj(i -> new Hook(
                                UUID.randomUUID(),
                                projects[Math.toIntExact(i)],
                                Long.toString(hookIds[Math.toIntExact(i)]),
                                ownershipHash))
                        .toList());
    }

    public static HookSet subscription(String nativeId, String route) {
        return HookSet.subscription(UUID.randomUUID(), new Hook(UUID.randomUUID(), null, nativeId, null), route);
    }

    /** Replaces what the connection holds, in the transaction that binds its workspace. */
    public static void store(
            TransactionTemplate transactions,
            ConnectionRepository connections,
            ConnectionHooks hooks,
            long workspaceId,
            long connectionId,
            HookSet next) {
        transactions.executeWithoutResult(status -> {
            Connection owner = connections
                    .findByIdAndWorkspaceId(connectionId, workspaceId)
                    .orElseThrow();
            hooks.replace(owner, hooks.of(owner), next);
        });
    }

    public static List<String> nativeIds(HookSet set) {
        return set.hooks().stream().map(Hook::nativeId).toList();
    }
}

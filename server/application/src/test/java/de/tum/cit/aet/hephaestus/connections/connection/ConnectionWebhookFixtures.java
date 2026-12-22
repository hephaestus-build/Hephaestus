package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionTemplate;

/** Webhooks for a test that starts from a connection which already holds them. */
public final class ConnectionWebhookFixtures {
    private ConnectionWebhookFixtures() {}

    public static WebhookSet groupHook(long nativeId, @Nullable String ownershipHash) {
        return WebhookSet.group(
                UUID.randomUUID(), new Hook(UUID.randomUUID(), null, Long.toString(nativeId), ownershipHash));
    }

    /** One webhook on each project, with the native id {@code hookIds[i]} on {@code projects[i]}. */
    public static WebhookSet projectHooks(String ownershipHash, long[] projects, long[] hookIds) {
        return WebhookSet.projects(
                UUID.randomUUID(),
                LongStream.range(0, projects.length)
                        .mapToObj(i -> new Hook(
                                UUID.randomUUID(),
                                projects[Math.toIntExact(i)],
                                Long.toString(hookIds[Math.toIntExact(i)]),
                                ownershipHash))
                        .toList());
    }

    public static WebhookSet subscription(String nativeId, String route) {
        return WebhookSet.subscription(UUID.randomUUID(), new Hook(UUID.randomUUID(), null, nativeId, null), route);
    }

    /** Replaces what the connection holds, in the transaction that binds its workspace. */
    public static void store(
            TransactionTemplate transactions,
            ConnectionRepository connections,
            ConnectionWebhooks webhooks,
            long workspaceId,
            long connectionId,
            WebhookSet next) {
        transactions.executeWithoutResult(status -> {
            Connection owner = connections
                    .findByIdAndWorkspaceId(connectionId, workspaceId)
                    .orElseThrow();
            webhooks.replace(owner, webhooks.of(owner), next);
        });
    }

    public static List<String> nativeIds(WebhookSet set) {
        return set.hooks().stream().map(Hook::nativeId).toList();
    }
}

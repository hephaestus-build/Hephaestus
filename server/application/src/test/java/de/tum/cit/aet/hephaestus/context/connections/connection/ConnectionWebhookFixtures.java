package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionTemplate;

/** Webhooks for a test that starts from a connection which already holds them. */
public final class ConnectionWebhookFixtures {
    private ConnectionWebhookFixtures() {}

    public static WebhookSet group(UUID registration, Hook hook) {
        return new WebhookSet(registration, Target.GROUP, null, List.of(hook));
    }

    public static WebhookSet projects(UUID registration, List<Hook> hooks) {
        return new WebhookSet(registration, Target.PROJECT, null, hooks);
    }

    public static WebhookSet subscription(UUID registration, Hook hook, String route) {
        return new WebhookSet(registration, Target.SUBSCRIPTION, route, List.of(hook));
    }

    public static WebhookSet groupHook(long nativeId, @Nullable String ownershipHash) {
        return group(UUID.randomUUID(), new Hook(UUID.randomUUID(), null, Long.toString(nativeId), ownershipHash));
    }

    /** One webhook on each project, with the native id {@code hookIds[i]} on {@code projects[i]}. */
    public static WebhookSet projectHooks(String ownershipHash, long[] projects, long[] hookIds) {
        return projects(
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
        return subscription(UUID.randomUUID(), new Hook(UUID.randomUUID(), null, nativeId, null), route);
    }

    /** Replaces what the connection holds, in the transaction that binds its workspace. */
    public static void store(
            TransactionTemplate transactions,
            ConnectionRepository connections,
            ConnectionWebhooks webhooks,
            long workspaceId,
            long connectionId,
            WebhookSet next) {
        WorkFixtures.inWorkspace(
                workspaceId,
                () -> Objects.requireNonNull(transactions.execute(status -> {
                    Connection owner = connections
                            .findByIdAndWorkspaceId(connectionId, workspaceId)
                            .orElseThrow();
                    webhooks.replace(owner, webhooks.of(owner), next);
                    return true;
                })));
    }

    public static List<String> nativeIds(WebhookSet set) {
        return set.hooks().stream().map(Hook::nativeId).toList();
    }
}

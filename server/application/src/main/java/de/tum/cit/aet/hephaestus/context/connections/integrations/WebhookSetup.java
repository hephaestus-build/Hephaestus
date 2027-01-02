package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Registers the webhooks of a connection at its provider. A provider that has no webhook for each connection has no bean
 * of this type.
 *
 * <p>Connection decides when to ask, records each creation before it is sent, and stores the result. An implementation
 * asks its provider, stores nothing and chooses no connection.
 */
public interface WebhookSetup {
    IntegrationKind kind();

    /** Whether this server can give a webhook an address and a secret. */
    boolean isConfigured();

    /** Whether the stored webhook posts to the address that this server gives it now. It sends no request. */
    boolean isCurrent(Binding binding, WebhookSet.Hook webhook);

    /** When subscriptions depend on selection, also check that the registration covers the selected contexts. */
    default Optional<Boolean> subscriptionsComplete(Binding binding) {
        return Optional.empty();
    }

    /**
     * Compares the stored webhooks with the ones that the connection needs. It changes nothing. An exception counts as
     * {@link Reason#NO_ANSWER}.
     *
     * @param readBack whether to read each stored webhook at the provider, also one that is current
     */
    Plan plan(Binding binding, boolean readBack);

    /**
     * The one webhook of the account that replaces the stored webhooks of its projects, or empty while the provider
     * allows none. Connection asks this only after a new credential, because {@link #plan} keeps the stored ones.
     */
    default Optional<Plan.Change> inPlaceOfProjectWebhooks(Binding binding) {
        return Optional.empty();
    }

    /** Creates one webhook of a plan. After an exception, the webhook can exist, as after {@link Creation.Unknown}. */
    Creation create(Binding binding, NewWebhook webhook);

    /** What the provider says about its last deliveries, or empty if it says nothing. */
    default Optional<Deliveries> readDeliveries(Binding binding) {
        return Optional.empty();
    }

    /**
     * An active connection as it was before the first request.
     *
     * @param accountLogin      the account that the workspace mirrors, or {@code null} for a connection that is no source
     * @param monitoredProjects the provider's IDs of the projects that the workspace monitors
     */
    record Binding(
            WorkspaceConnectionRef ref,
            long lifecycleGeneration,
            long credentialsGeneration,
            ConnectionConfig config,
            @Nullable String accountLogin,
            Set<Long> monitoredProjects,
            WebhookSet stored) {}

    sealed interface Plan {
        /** Everything stays as it is. */
        record Keep(Reason reason) implements Plan {}

        /**
         * The webhooks to create, or none if the stored ones are right.
         *
         * @param registration the stored registration, which each new webhook then joins on its own. A new registration
         *     replaces the stored one when all its webhooks exist
         * @param delivering   the IDs of the stored webhooks whose deliveries the receiver accepts, also while their
         *     replacement is created
         * @param refused      the projects that the provider refuses a webhook
         * @param ownership    for a stored webhook that records no ownership, the one that the provider shows
         */
        record Change(
                UUID registration,
                WebhookSet.Target target,
                List<NewWebhook> create,
                Set<UUID> delivering,
                Set<Long> refused,
                Map<UUID, String> ownership)
                implements Plan {
            public static Change nothing(WebhookSet.Target target) {
                return new Change(UUID.randomUUID(), target, List.of(), Set.of(), Set.of(), Map.of());
            }

            public static Change of(WebhookSet.Target target, NewWebhook webhook) {
                return new Change(UUID.randomUUID(), target, List.of(webhook), Set.of(), Set.of(), Map.of());
            }
        }
    }

    enum Reason {
        /** A stored webhook posts to another public address, so another instance can be using it. */
        OTHER_PUBLIC_ADDRESS,
        /** A server with a newer key registered a stored webhook. */
        NEWER_KEY,
        /** The provider refuses every webhook that the connection needs. */
        REFUSED,
        /** The provider gave no usable answer. */
        NO_ANSWER,
        /** The connection has no credential or no account to register a webhook for. */
        NOT_USABLE
    }

    /**
     * A webhook that the provider does not have yet.
     *
     * @param id    chosen here, so that the webhook's address or name can carry it
     * @param route the route that a subscription posts to
     */
    record NewWebhook(
            UUID id,
            @Nullable Long projectId,
            String url,
            String secret,
            @Nullable String route,
            @Nullable String subscription) {
        public NewWebhook(UUID id, @Nullable Long projectId, String url, String secret, @Nullable String route) {
            this(id, projectId, url, secret, route, null);
        }

        public WebhookSet.Hook created(String nativeId) {
            return new WebhookSet.Hook(id, projectId, nativeId, ProviderResource.fingerprint(url), subscription);
        }

        @Override
        public String toString() {
            return "NewWebhook[id=" + id + "]";
        }
    }

    sealed interface Creation {
        record Created(String nativeId) implements Creation {}

        /**
         * The request was not sent, or the provider refused it before it stored anything.
         *
         * @param lasting whether the same request meets the same refusal until somebody changes something at the provider
         */
        record NotCreated(boolean lasting) implements Creation {}

        /** The webhook can exist. Its record stays open until a look at the provider finds it. */
        record Unknown() implements Creation {}
    }

    /**
     * What the provider says about the last delivery of each webhook.
     *
     * @param notConnected   whether one did not reach this server
     * @param answeredError  whether this server answered one with an error
     * @param complete       whether the provider told the last delivery of every webhook
     */
    record Deliveries(boolean notConnected, boolean answeredError, boolean complete) {}
}

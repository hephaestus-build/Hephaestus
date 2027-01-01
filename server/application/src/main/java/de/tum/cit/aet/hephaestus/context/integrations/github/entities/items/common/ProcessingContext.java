package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Unified context for processing git provider data from any source (sync or webhook).
 *
 * <p>This context carries all the information needed to process data consistently, regardless of
 * whether it came from a scheduled GraphQL sync or a webhook event.
 *
 * <h2>Transaction Requirements</h2>
 *
 * <p><b>Important:</b> The {@code repository} field contains a JPA entity reference. This context
 * MUST only be used within an active transaction/session. Accessing lazy-loaded relationships
 * outside a transaction will cause {@code LazyInitializationException}.
 *
 * <p>An event that leaves the transaction takes {@link #event()}, which keeps no entity.
 *
 * <h2>Future ETL Extraction</h2>
 *
 * <p>When extracting context.entities.items.scm as a standalone ETL component, this record should be
 * refactored to remove the JPA entity dependency. Consider:
 *
 * <ul>
 *   <li>Replace {@code Repository} with a {@code RepositoryRef} or ID reference
 *   <li>Create separate contexts for sync vs. event publishing
 * </ul>
 *
 * @param scopeId The scope this data belongs to
 * @param repository The repository being processed (JPA entity - transaction required)
 * @param serverId The provider instance that scopes native IDs
 * @param providerType The kind known to the sync or webhook adapter
 * @param observedAt When Hephaestus received what is processed: when the inbox stored the webhook,
 *     or when a sync asked for the page. Issue, pull request, merge request and milestone processing compare this
 *     time.
 *     Sync callers capture it before the provider request and set it with {@link #withObservedAt}.
 *     A payload handled outside a delivery is observed when it is handled, as a core inbox event is.
 * @param correlationId Unique ID for distributed tracing - correlates all log entries and events
 *     from a single webhook or sync operation
 * @param webhookAction The webhook action (e.g. "opened", "closed") if from webhook
 * @param source Whether data came from sync or webhook
 * @param actorUserId Local user ID of the webhook sender, not the issue author; absent for sync
 */
public record ProcessingContext(
        @Nullable Long scopeId,
        @Nullable Repository repository,
        @Nullable Long serverId,
        @Nullable IdentityProviderType providerType,
        Instant observedAt,
        String correlationId,
        @Nullable String webhookAction,
        DataSource source,
        @Nullable Long actorUserId) {
    /** The same processing, of what Hephaestus received at {@code observedAt}. */
    public ProcessingContext withObservedAt(Instant observedAt) {
        return new ProcessingContext(
                scopeId,
                repository,
                serverId,
                providerType,
                observedAt,
                correlationId,
                webhookAction,
                source,
                actorUserId);
    }

    /** The webhook sender is not necessarily the developer whose work is reviewed. */
    public ProcessingContext withActorUserId(@Nullable Long actorUserId) {
        return new ProcessingContext(
                scopeId,
                repository,
                serverId,
                providerType,
                observedAt,
                correlationId,
                webhookAction,
                source,
                actorUserId);
    }

    /**
     * Creates a context for scheduled sync operations.
     */
    public static ProcessingContext forSync(
            @Nullable Long scopeId, @Nullable Repository repository, IdentityProviderType type) {
        return new ProcessingContext(
                scopeId,
                repository,
                repository != null ? repository.getServerId() : null,
                repository != null && repository.getServerId() != null ? type : null,
                Instant.now(),
                UUID.randomUUID().toString(),
                null,
                DataSource.GRAPHQL_SYNC,
                null);
    }

    /**
     * Creates a context for sync operations that are not repository-scoped
     * (e.g., organization-level project sync, team sync).
     */
    public static ProcessingContext forSync(@Nullable Long scopeId, Long serverId, IdentityProviderType type) {
        return new ProcessingContext(
                scopeId,
                null,
                serverId,
                type,
                Instant.now(),
                UUID.randomUUID().toString(),
                null,
                DataSource.GRAPHQL_SYNC,
                null);
    }

    /**
     * Creates a context for webhook event processing.
     */
    public static ProcessingContext forWebhook(
            @Nullable Long scopeId, Repository repository, String action, IdentityProviderType type) {
        return new ProcessingContext(
                scopeId,
                repository,
                repository != null ? repository.getServerId() : null,
                repository != null && repository.getServerId() != null ? type : null,
                Instant.now(),
                UUID.randomUUID().toString(),
                action,
                DataSource.WEBHOOK,
                null);
    }

    /**
     * Checks if this processing was triggered by a webhook.
     */
    public boolean isWebhook() {
        return source == DataSource.WEBHOOK;
    }

    /**
     * Checks if this processing was triggered by a scheduled sync.
     */
    public boolean isSync() {
        return source == DataSource.GRAPHQL_SYNC;
    }

    /** The context of the event that tells of this write. */
    public EventContext event() {
        return new EventContext(
                UUID.randomUUID(),
                observedAt,
                scopeId,
                repository == null ? null : repository.ref(),
                source,
                webhookAction,
                correlationId,
                providerType,
                actorUserId);
    }
}

package de.tum.cit.aet.hephaestus.work.scm.events;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The event actor initiated the action and need not be the developer whose work is reviewed. */
public record EventContext(
        @NonNull UUID eventId,
        @NonNull Instant occurredAt,
        @Nullable Long scopeId,
        @Nullable RepositoryRef repository,
        @NonNull DataSource source,
        @Nullable String webhookAction,
        @NonNull String correlationId,
        @Nullable IdentityProviderType providerType,
        @Nullable Long actorUserId,
        @Nullable String sourceKey) {

    public EventContext(
            @NonNull UUID eventId,
            @NonNull Instant occurredAt,
            @Nullable Long scopeId,
            @Nullable RepositoryRef repository,
            @NonNull DataSource source,
            @Nullable String webhookAction,
            @NonNull String correlationId,
            @Nullable IdentityProviderType providerType,
            @Nullable Long actorUserId) {
        this(
                eventId,
                occurredAt,
                scopeId,
                repository,
                source,
                webhookAction,
                correlationId,
                providerType,
                actorUserId,
                null);
    }

    public EventContext(
            @NonNull UUID eventId,
            @NonNull Instant occurredAt,
            @Nullable Long scopeId,
            @Nullable RepositoryRef repository,
            @NonNull DataSource source,
            @Nullable String webhookAction,
            @NonNull String correlationId,
            @Nullable IdentityProviderType providerType) {
        this(eventId, occurredAt, scopeId, repository, source, webhookAction, correlationId, providerType, null);
    }

    public static EventContext from(ProcessingContext ctx) {
        return new EventContext(
                UUID.randomUUID(),
                ctx.observedAt(),
                ctx.scopeId(),
                ctx.repository() != null ? RepositoryRef.from(ctx.repository()) : null,
                ctx.source(),
                ctx.webhookAction(),
                ctx.correlationId(),
                ctx.providerType(),
                ctx.actorUserId());
    }

    public static EventContext forSync(
            @Nullable Long scopeId,
            @Nullable RepositoryRef repository,
            @Nullable IdentityProviderType providerType,
            Instant occurredAt) {
        return new EventContext(
                UUID.randomUUID(),
                occurredAt,
                scopeId,
                repository,
                DataSource.GRAPHQL_SYNC,
                null,
                UUID.randomUUID().toString(),
                providerType);
    }

    /**
     * This context for the provider event {@code sourceKey} names: its own identity, such as the action and the
     * payload's {@code updated_at}. An occasion recorded under it is recorded once, however often the event arrives.
     */
    public EventContext withSourceKey(@Nullable String sourceKey) {
        return new EventContext(
                eventId,
                occurredAt,
                scopeId,
                repository,
                source,
                webhookAction,
                correlationId,
                providerType,
                actorUserId,
                sourceKey);
    }

    /**
     * This context for a change that the payload shows but does not name. The sender of the webhook did not
     * make it, and it can be much older than the webhook, so it has no action and no actor.
     */
    public EventContext withoutReport() {
        return new EventContext(
                eventId, occurredAt, scopeId, repository, source, null, correlationId, providerType, null, null);
    }

    /** Whether a webhook reports this event as its own action. If not, only the provider's dates tell its age. */
    public boolean isReported() {
        return isWebhook() && webhookAction != null;
    }

    public boolean isWebhook() {
        return source == DataSource.WEBHOOK;
    }

    public boolean isSync() {
        return source == DataSource.GRAPHQL_SYNC || source == DataSource.REST_SYNC;
    }

    public boolean isGitHub() {
        return providerType == IdentityProviderType.GITHUB;
    }

    public boolean isGitLab() {
        return providerType == IdentityProviderType.GITLAB;
    }
}

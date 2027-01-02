package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One write of what a delivery or a sync says about a project. It holds an entity, so it stays inside the transaction;
 * an event that leaves the transaction takes {@link #event()}.
 *
 * @param observedAt When Hephaestus received what is processed: when the inbox stored the delivery, or when a sync asked
 *     for the page. A sync takes this time before the request and sets it with {@link #withObservedAt}.
 * @param actorUserId our id of the person who acted, who need not be the author; empty for a sync
 */
public record ProcessingContext(
        long workspaceId,
        Project project,
        Instant observedAt,
        String correlationId,
        @Nullable String webhookAction,
        DataSource source,
        @Nullable Long actorUserId) {

    public static ProcessingContext forSync(long workspaceId, Project project) {
        return started(workspaceId, project, null, DataSource.GRAPHQL_SYNC);
    }

    public static ProcessingContext forWebhook(long workspaceId, Project project, String action) {
        return started(workspaceId, project, action, DataSource.WEBHOOK);
    }

    private static ProcessingContext started(
            long workspaceId, Project project, @Nullable String action, DataSource source) {
        return new ProcessingContext(
                workspaceId, project, Instant.now(), UUID.randomUUID().toString(), action, source, null);
    }

    public ProcessingContext withObservedAt(Instant observedAt) {
        return new ProcessingContext(
                workspaceId, project, observedAt, correlationId, webhookAction, source, actorUserId);
    }

    public ProcessingContext withActorUserId(@Nullable Long actorUserId) {
        return new ProcessingContext(
                workspaceId, project, observedAt, correlationId, webhookAction, source, actorUserId);
    }

    public long serverId() {
        return project.getServerId();
    }

    public boolean isSync() {
        return source == DataSource.GRAPHQL_SYNC;
    }

    /** The context of the event that tells of this write. */
    public EventContext event() {
        return new EventContext(
                UUID.randomUUID(),
                observedAt,
                workspaceId,
                project.ref(),
                source,
                webhookAction,
                correlationId,
                IdentityProviderType.GITLAB,
                actorUserId);
    }
}

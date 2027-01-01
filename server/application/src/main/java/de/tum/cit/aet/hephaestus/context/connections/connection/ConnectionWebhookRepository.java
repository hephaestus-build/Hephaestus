package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The webhook rows. Row security shows them only to a transaction that bound their workspace, so {@link ConnectionWebhooks}
 * is the one caller. {@link #findHolders} is the exception: a delivery names its webhook before its workspace is known.
 */
@Transactional(readOnly = true)
interface ConnectionWebhookRepository extends Repository<ConnectionWebhook, UUID> {
    record HookRow(
            UUID registration,
            Target target,
            @Nullable String route,
            UUID id,
            @Nullable Long projectId,
            String nativeId,
            @Nullable String ownershipHash,
            @Nullable String subscription) {}

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookRepository$HookRow(
                r.id, r.target, r.route, h.id, h.projectId, h.nativeId, h.ownershipHash, h.subscription)
            FROM ConnectionWebhookRegistration r
            JOIN ConnectionWebhook h ON h.registrationId = r.id AND h.workspaceId = r.workspaceId
            WHERE r.workspaceId = :workspaceId AND r.connectionId = :connectionId
            """)
    List<HookRow> findHooks(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookRepository$HookRow(
                r.id, r.target, r.route, h.id, h.projectId, h.nativeId, h.ownershipHash, h.subscription)
            FROM ConnectionWebhookRegistration r
            JOIN ConnectionWebhook h ON h.registrationId = r.id AND h.workspaceId = r.workspaceId
            WHERE r.workspaceId = :workspaceId AND r.connectionId = :connectionId
              AND r.id = :registration AND h.id = :hook
            """)
    List<HookRow> findHook(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("registration") UUID registration,
            @Param("hook") UUID hook);

    /** The foreign key of the webhooks cascades. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
            DELETE FROM ConnectionWebhookRegistration r
            WHERE r.workspaceId = :workspaceId AND r.connectionId = :connectionId
            """)
    void deleteRegistration(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM ConnectionWebhook h WHERE h.workspaceId = :workspaceId AND h.id IN :hooks")
    void deleteHooks(@Param("workspaceId") long workspaceId, @Param("hooks") Collection<UUID> hooks);

    /** Which connection stores a webhook with this native id. {@code route} is that of a subscription. */
    interface HolderRow {
        long getWorkspaceId();

        long getConnectionId();

        UUID getHookId();

        @Nullable
        Long getProjectId();

        @Nullable
        String getRoute();
    }

    @WorkspaceAgnostic(
            "The provider's webhook id selects the workspace; the owner function returns the key of its holder")
    @Query(value = """
            SELECT workspace_id AS "workspaceId", connection_id AS "connectionId", webhook_id AS "hookId",
                   project_id AS "projectId", route AS "route"
            FROM public.connection_webhook_holders(:target, :nativeId)
            """, nativeQuery = true)
    List<HolderRow> findHolders(@Param("target") String target, @Param("nativeId") String nativeId);
}

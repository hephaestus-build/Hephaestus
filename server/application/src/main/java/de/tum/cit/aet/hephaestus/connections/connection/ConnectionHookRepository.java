package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.HookSet.Target;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The hook rows. Row security shows them only to a transaction that bound their workspace, so {@link ConnectionHooks}
 * is the one caller. {@link #findHolders} is the exception: a delivery names its hook before its workspace is known.
 */
interface ConnectionHookRepository extends Repository<ConnectionHook, UUID> {
    record HookRow(
            UUID registration,
            Target target,
            @Nullable String route,
            UUID id,
            @Nullable Long projectId,
            String nativeId,
            @Nullable String ownershipHash) {}

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookRepository$HookRow(
                r.id, r.target, r.route, h.id, h.projectId, h.nativeId, h.ownershipHash)
            FROM ConnectionHookRegistration r
            JOIN ConnectionHook h ON h.registrationId = r.id AND h.workspaceId = r.workspaceId
            WHERE r.workspaceId = :workspaceId AND r.connectionId = :connectionId
            """)
    List<HookRow> findHooks(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookRepository$HookRow(
                r.id, r.target, r.route, h.id, h.projectId, h.nativeId, h.ownershipHash)
            FROM ConnectionHookRegistration r
            JOIN ConnectionHook h ON h.registrationId = r.id AND h.workspaceId = r.workspaceId
            WHERE r.workspaceId = :workspaceId AND r.connectionId = :connectionId
              AND r.id = :registration AND h.id = :hook
            """)
    List<HookRow> findHook(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("registration") UUID registration,
            @Param("hook") UUID hook);

    /** The foreign key of the hooks cascades. */
    @Modifying
    @Query("""
            DELETE FROM ConnectionHookRegistration r
            WHERE r.workspaceId = :workspaceId AND r.connectionId = :connectionId
            """)
    void deleteRegistration(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Modifying
    @Query("DELETE FROM ConnectionHook h WHERE h.workspaceId = :workspaceId AND h.id IN :hooks")
    void deleteHooks(@Param("workspaceId") long workspaceId, @Param("hooks") Collection<UUID> hooks);

    /** Which connection stores a hook with this native id. {@code route} is that of a subscription. */
    interface HolderRow {
        long getWorkspaceId();

        long getConnectionId();

        UUID getHookId();

        @Nullable
        Long getProjectId();

        @Nullable
        String getRoute();
    }

    @WorkspaceAgnostic("The provider's hook id selects the workspace; the owner function returns the key of its holder")
    @Query(value = """
            SELECT workspace_id AS "workspaceId", connection_id AS "connectionId", hook_id AS "hookId",
                   project_id AS "projectId", route AS "route"
            FROM public.connection_hook_holders(:target, :nativeId)
            """, nativeQuery = true)
    List<HolderRow> findHolders(@Param("target") String target, @Param("nativeId") String nativeId);
}

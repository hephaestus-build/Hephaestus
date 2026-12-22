package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The reads of a connection that only Outline needs. */
@org.springframework.stereotype.Repository
public interface OutlineConnectionRepository extends Repository<Connection, Long> {
    record SourceRow(
            long id,
            IntegrationState state,
            ConnectionConfig config,
            @Nullable String instanceKey,
            @Nullable String outlineOrigin) {}

    /** The active connections of a workspace, or the named one in any state. The type of the config tells the provider. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.outline.OutlineConnectionRepository$SourceRow(
                c.id, c.state, c.config, c.instanceKey, c.outlineOrigin)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId
              AND ((:connectionId IS NOT NULL AND c.id = :connectionId)
                OR (:connectionId IS NULL AND c.state = de.tum.cit.aet.hephaestus.connections.api.IntegrationState.ACTIVE))
            ORDER BY c.createdAt DESC
            """)
    List<SourceRow> findSources(long workspaceId, @Nullable Long connectionId);

    /**
     * Resolves the ACTIVE Outline Connection that registered {@code subscriptionId} — a single
     * indexed probe on {@code ix_connection_outline_subscription} (a partial expression index on
     * {@code (config ->> 'webhookSubscriptionId') WHERE kind='OUTLINE' AND state='ACTIVE'}).
     *
     * <p>It runs once per consumed delivery, and the subscription id comes from the delivery body. It
     * must therefore cost O(1) regardless of how many workspaces have Outline connected.
     *
     * <p>Native, not JPQL: JPQL cannot express the Postgres {@code ->>} JSONB operator, and the
     * predicate must be literally {@code kind = 'OUTLINE' AND state = 'ACTIVE'} for the planner to
     * pick the partial index. {@code workspace_id} is in the projection, which is what the tenancy
     * statement inspector requires; the query is deliberately cross-workspace because the
     * subscription id IS the tenant selector — see {@code OutlineAccess#forDelivery},
     * which fails closed on a non-unique match.
     *
     * <p>Returns a list (not {@code Optional}) so a corrupt fleet-wide duplicate surfaces as an
     * ambiguity the caller can reject, rather than as a {@code NonUniqueResultException} thrown at
     * an anonymous caller.
     */
    @Query(value = """
        SELECT c.workspace_id AS "workspaceId", c.id AS "connectionId",
               c.config ->> 'serverUrl' AS "serverUrl",
               c.config ->> 'webhookRoute' AS "route"
        FROM connection c
        WHERE c.kind = 'OUTLINE'
          AND c.state = 'ACTIVE'
          AND c.config ->> 'webhookSubscriptionId' = :subscriptionId
        """, nativeQuery = true)
    List<SubscriptionRow> findActiveBySubscriptionId(@Param("subscriptionId") String subscriptionId);

    /**
     * Every ACTIVE Outline connection and the route its change-notification subscription posts to ({@code null} when
     * none is registered). Deliberately unscoped: the server projects the routes of every workspace to the receiver,
     * which holds no database, and heals the connections that have none.
     */
    @Query(value = """
        SELECT c.workspace_id AS "workspaceId",
               c.config ->> 'webhookRoute' AS "route"
        FROM connection c
        WHERE c.kind = 'OUTLINE'
          AND c.state = 'ACTIVE'
        """, nativeQuery = true)
    List<RouteRow> findActiveRoutes();

    /** One ACTIVE Outline connection's workspace and webhook route. */
    interface RouteRow {
        Long getWorkspaceId();

        @Nullable
        String getRoute();
    }

    /**
     * The (workspace, server, route) behind one Outline change-notification
     * subscription. Aliases in the native query above are quoted so the JDBC column labels match
     * these getters exactly (Postgres folds unquoted identifiers to lower-case).
     */
    interface SubscriptionRow {
        long getConnectionId();

        long getWorkspaceId();

        @Nullable
        String getServerUrl();

        @Nullable
        String getRoute();
    }
}

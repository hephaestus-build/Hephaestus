package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** The reads of a connection that only Outline needs. */
@org.springframework.stereotype.Repository
public interface OutlineConnectionRepository extends Repository<Connection, Long> {
    record SourceRow(
            long id,
            long workspaceId,
            ConnectionState state,
            ConnectionConfig config,
            @Nullable String providerAccountId,
            @Nullable String origin) {}

    /** The active connections of a workspace, or the named one in any state. The type of the config tells the provider. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConnectionRepository$SourceRow(
                c.id, c.workspaceId, c.state, c.config, c.providerAccountId, c.origin)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId
              AND ((:connectionId IS NOT NULL AND c.id = :connectionId)
                OR (:connectionId IS NULL AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE))
            ORDER BY c.createdAt DESC
            """)
    List<SourceRow> findSources(long workspaceId, @Nullable Long connectionId);

    /** The connections of every workspace to one of these servers, in any state. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConnectionRepository$SourceRow(
                c.id, c.workspaceId, c.state, c.config, c.providerAccountId, c.origin)
            FROM Connection c
            WHERE c.kind = de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind.OUTLINE AND c.origin IN :origins
            ORDER BY c.id
            """)
    List<SourceRow> findSourcesAt(Collection<String> origins);
}

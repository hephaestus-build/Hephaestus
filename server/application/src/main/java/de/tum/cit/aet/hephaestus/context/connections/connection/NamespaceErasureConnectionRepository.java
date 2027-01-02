package de.tum.cit.aet.hephaestus.context.connections.connection;

import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The connections of live personal workspaces whose login the workspaces' purges erase (#6172). */
@Transactional(readOnly = true)
public interface NamespaceErasureConnectionRepository
        extends Repository<NamespaceErasureConnection, NamespaceErasureConnection.Key> {

    @Query(
            value = "SELECT connection_id FROM workspace_namespace_erasure_connection WHERE workspace_id = :workspaceId"
                    + " ORDER BY connection_id",
            nativeQuery = true)
    List<Long> findConnectionIds(@Param("workspaceId") long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value = "INSERT INTO workspace_namespace_erasure_connection (workspace_id, connection_id, created_at)"
                    + " SELECT :workspaceId, c, now() FROM unnest(CAST(:ids AS bigint[])) c ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int awaitPurge(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value = "DELETE FROM workspace_namespace_erasure_connection WHERE workspace_id = :workspaceId",
            nativeQuery = true)
    int deleteByWorkspace(@Param("workspaceId") long workspaceId);
}

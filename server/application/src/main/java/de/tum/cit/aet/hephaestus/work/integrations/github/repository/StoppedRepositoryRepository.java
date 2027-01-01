package de.tum.cit.aet.hephaestus.work.integrations.github.repository;

import java.util.Set;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The repositories that a workspace stopped on one connection. A stop outlives the stored repository. Only an upgrade
 * writes one, so the table has no entity. The transaction must have bound the workspace, or row security hides every
 * row and refuses every write.
 */
@Transactional(readOnly = true)
interface StoppedRepositoryRepository extends Repository<ConnectedRepository, Long> {
    // An explicit inclusion on this connection overrides a stop that names no connection.
    @NativeQuery("""
        SELECT s.native_id FROM github.stopped_repository s
        WHERE s.workspace_id = :workspaceId AND NOT s.included
            AND (s.connection_id = :connectionId OR (s.connection_id IS NULL AND NOT EXISTS (
                SELECT 1 FROM github.stopped_repository choice
                WHERE choice.workspace_id = s.workspace_id AND choice.provider_id = s.provider_id
                  AND choice.native_id = s.native_id AND choice.connection_id = :connectionId)))
        """)
    Set<Long> findStopped(long workspaceId, long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("DELETE FROM github.stopped_repository WHERE workspace_id = :workspaceId")
    void deleteAllByWorkspaceId(long workspaceId);
}

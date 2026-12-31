package de.tum.cit.aet.hephaestus.work.integrations.github.repository;

import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** The transaction must have bound the workspace, or row security hides every row and refuses every write. */
@Repository
interface StoppedRepositoryRepository extends JpaRepository<StoppedRepository, Long> {
    @Query("""
            SELECT s.nativeId FROM StoppedRepository s
            WHERE s.workspaceId = :workspaceId AND s.included = false
                AND (s.connectionId = :connectionId OR (s.connectionId IS NULL AND NOT EXISTS (
                    SELECT 1 FROM StoppedRepository choice
                    WHERE choice.workspaceId = s.workspaceId AND choice.providerId = s.providerId
                      AND choice.nativeId = s.nativeId AND choice.connectionId = :connectionId)))
            """)
    Set<Long> findStopped(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Modifying
    @Query("DELETE FROM StoppedRepository s WHERE s.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);
}

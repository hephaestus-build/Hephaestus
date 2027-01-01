package de.tum.cit.aet.hephaestus.practices.practice;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes a purged workspace's practices, drafts too. It holds only deletes, so that the draft check exempts no
 * practice read.
 */
@Transactional(readOnly = true)
interface PracticePurgeRepository extends Repository<Practice, Long> {

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM practice WHERE workspace_id = :workspaceId", nativeQuery = true)
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    /** After the practice versions, which name the packages. */
    @Query(value = "SELECT CAST(public.delete_practice_workflows(:workspaceId) AS text)", nativeQuery = true)
    String deleteWorkflowsByWorkspaceId(@Param("workspaceId") long workspaceId);
}

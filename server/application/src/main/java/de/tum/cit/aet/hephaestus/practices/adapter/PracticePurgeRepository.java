package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.practices.model.Practice;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Deletes a purged workspace's practices. Native SQL, so the draft filter hides none of them. It holds only this
 * delete, so that the draft check exempts no practice read.
 */
interface PracticePurgeRepository extends Repository<Practice, Long> {

    @Modifying
    @Query(value = "DELETE FROM practice WHERE workspace_id = :workspaceId", nativeQuery = true)
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);
}

package de.tum.cit.aet.hephaestus.mentor.conversation.support;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
@WorkspaceAgnostic("A support share belongs to the account that shared it and to its one recipient, not to a workspace")
interface SupportShareRepository extends JpaRepository<SupportShare, UUID> {

    /**
     * Deletes up to {@code batch} shares that ended, by revocation or expiry, before {@code cutoff}. A share that another
     * transaction holds is skipped, and the next run deletes it.
     */
    @Modifying
    @Query(value = """
        DELETE FROM support_share WHERE id IN (
          SELECT id FROM support_share
           WHERE LEAST(expires_at, COALESCE(revoked_at, expires_at)) < :cutoff
           ORDER BY id LIMIT :batch FOR UPDATE SKIP LOCKED)
        """, nativeQuery = true)
    int deleteEndedBefore(@Param("cutoff") Instant cutoff, @Param("batch") int batch);
}

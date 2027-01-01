package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
@Transactional(readOnly = true)
public interface WorkCopyGenerationRepository extends Repository<WorkCopyGeneration, WorkCopyGeneration.Key> {
    @Transactional(propagation = Propagation.MANDATORY)
    default boolean superseded(long workspaceId, String copyLane, int generation) {
        return lockedGeneration(workspaceId, copyLane)
                        .orElseThrow(() -> new IllegalStateException("The work copy has no generation lane."))
                > generation;
    }

    @Query(value = """
        SELECT last_generation FROM work_copy_generation
        WHERE workspace_id = :workspaceId AND copy_lane = :copyLane
        FOR SHARE
        """, nativeQuery = true)
    Optional<Integer> lockedGeneration(@Param("workspaceId") long workspaceId, @Param("copyLane") String copyLane);

    /** The lane rises to {@code generation} and never falls. Empty when the lane belongs to another account. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
        WITH applied AS (
          INSERT INTO work_copy_generation (workspace_id, account_id, copy_lane, last_generation)
          VALUES (:workspaceId, :accountId, :copyLane, :generation)
          ON CONFLICT (workspace_id, copy_lane) DO UPDATE
          SET last_generation = GREATEST(work_copy_generation.last_generation, excluded.last_generation)
          WHERE work_copy_generation.account_id = excluded.account_id
          RETURNING last_generation
        )
        SELECT last_generation FROM applied
        """, nativeQuery = true)
    Optional<Integer> raise(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("copyLane") String copyLane,
            @Param("generation") int generation);

    /** Keeps the existing lane and floor so queued actions can still resolve their marker. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Verified account absorption moves the generation lanes owned by the unclaimed account")
    @Modifying
    @Query(value = """
        UPDATE work_copy_generation SET account_id = :claimedAccountId WHERE account_id = :unclaimedAccountId
        """, nativeQuery = true)
    void absorbAccount(long claimedAccountId, long unclaimedAccountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM WorkCopyGeneration g WHERE g.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);
}

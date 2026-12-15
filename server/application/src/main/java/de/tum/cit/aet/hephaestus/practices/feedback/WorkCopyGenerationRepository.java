package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
public interface WorkCopyGenerationRepository extends Repository<WorkCopyGeneration, WorkCopyGeneration.Key> {
    @Transactional(propagation = Propagation.MANDATORY)
    default int next(long workspaceId, long accountId, String copyLane) {
        return write(workspaceId, accountId, copyLane, 1, true)
                .orElseThrow(
                        () -> new IllegalStateException("The copy generation lane has another owner or is exhausted."));
    }

    @Transactional
    default void raiseFloor(long workspaceId, long accountId, String copyLane, int observedMax) {
        if (observedMax < 1 || observedMax == Integer.MAX_VALUE)
            throw new IllegalArgumentException("A provider generation must leave room for the next copy.");
        if (write(workspaceId, accountId, copyLane, observedMax, false).isEmpty())
            throw new IllegalStateException("A copy generation lane already belongs to another account.");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    default boolean superseded(long workspaceId, String copyLane, int generation) {
        return lockedGeneration(workspaceId, copyLane)
                        .orElseThrow(() -> new IllegalStateException("The work copy has no generation lane."))
                > generation;
    }

    /** Holds the generation through the transaction that admits a first write. */
    @Query(value = """
        SELECT last_generation FROM work_copy_generation
        WHERE workspace_id = :workspaceId AND copy_lane = :copyLane
        FOR SHARE
        """, nativeQuery = true)
    Optional<Integer> lockedGeneration(@Param("workspaceId") long workspaceId, @Param("copyLane") String copyLane);

    /**
     * Waits for a send that takes the lane's next generation and holds the lane until the caller's transaction ends, so
     * the caller's next read sees that send's copies.
     */
    @Query(value = """
        SELECT last_generation FROM work_copy_generation
        WHERE workspace_id = :workspaceId AND copy_lane = :copyLane
        FOR UPDATE
        """, nativeQuery = true)
    Optional<Integer> lockLane(@Param("workspaceId") long workspaceId, @Param("copyLane") String copyLane);

    /** {@code increment} takes the next generation; otherwise the lane rises to {@code generation} and never falls. */
    @Query(value = """
        WITH applied AS (
          INSERT INTO work_copy_generation (workspace_id, account_id, copy_lane, last_generation)
          VALUES (:workspaceId, :accountId, :copyLane, :generation)
          ON CONFLICT (workspace_id, copy_lane) DO UPDATE
          SET last_generation = CASE WHEN :increment THEN work_copy_generation.last_generation + 1
              ELSE GREATEST(work_copy_generation.last_generation, excluded.last_generation) END
          WHERE work_copy_generation.account_id = excluded.account_id
            AND (NOT :increment OR work_copy_generation.last_generation < 2147483647)
          RETURNING last_generation
        )
        SELECT last_generation FROM applied
        """, nativeQuery = true)
    Optional<Integer> write(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("copyLane") String copyLane,
            @Param("generation") int generation,
            @Param("increment") boolean increment);

    /** Keeps the existing lane and floor so queued actions can still resolve their marker. */
    @WorkspaceAgnostic("Verified account absorption moves the generation lanes owned by the unclaimed account")
    @Modifying
    @Query(value = """
        UPDATE work_copy_generation SET account_id = :claimedAccountId WHERE account_id = :unclaimedAccountId
        """, nativeQuery = true)
    void absorbAccount(long claimedAccountId, long unclaimedAccountId);
}

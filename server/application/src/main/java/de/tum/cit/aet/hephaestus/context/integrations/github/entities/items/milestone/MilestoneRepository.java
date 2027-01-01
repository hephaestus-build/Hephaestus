package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repository for milestone entities.
 *
 * <p>Milestones are shared mirror rows of a repository. Reads key on the repository or on the
 * milestone's provider identity.
 */
@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
@Transactional(readOnly = true)
public interface MilestoneRepository extends JpaRepository<Milestone, Long> {
    /** Every workspace's mirror rows. Only tests call it, to check what sync stored; production code reads by scope. */
    @Override
    @WorkspaceAgnostic("Reads every workspace's mirror rows; only tests call it, to check what sync stored")
    long count();

    /** Every workspace's mirror rows. Only tests call it, to check what sync stored; production code reads by scope. */
    @Override
    @WorkspaceAgnostic("Reads every workspace's mirror rows; only tests call it, to check what sync stored")
    List<Milestone> findAll();

    Optional<Milestone> findByNativeIdAndServerId(Long nativeId, Long serverId);

    List<Milestone> findAllByRepository_Id(Long repositoryId);

    @Query("""
        SELECT m
        FROM Milestone m
        WHERE m.number = :number
        AND m.repository.id = :repositoryId
        """)
    Optional<Milestone> findByNumberAndRepositoryId(
            @Param("number") Integer number, @Param("repositoryId") Long repositoryId);

    /**
     * Locks the milestone without loading it, so a compare with its stored state and the write after it are atomic.
     * It must be the transaction's first read of the milestone: the caller then reads it through
     * {@link #findByNumberAndRepositoryId}, which sees what the last writer committed.
     */
    @WorkspaceAgnostic("Sync locks one shared mirror row of a repository taken from the provider event")
    @Query(
            value = "SELECT id FROM github.milestone WHERE repository_id = :repositoryId AND number = :number"
                    + " FOR NO KEY UPDATE",
            nativeQuery = true)
    Optional<Long> lockByRepositoryIdAndNumber(@Param("repositoryId") long repositoryId, @Param("number") int number);

    /**
     * Atomically inserts a milestone if absent (race-condition safe).
     * <p>
     * Uses PostgreSQL's ON CONFLICT DO NOTHING to handle concurrent inserts
     * on the unique constraint (number, repository_id). This eliminates the race
     * condition where two threads both check for existence and try to insert.
     * <p>
     * {@code lastSyncAt} is when the row was written, on the clock that a later sync's request time uses: without it,
     * a sync at the same provider version could never refresh the row.
     *
     * @return 1 if inserted, 0 if duplicate (milestone with same repo+number exists)
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO github.milestone (
            native_id, server_id, number, title, description, state, html_url, due_on,
            repository_id, created_at, updated_at, last_sync_at
        )
        VALUES (
            :nativeId, :serverId, :number, :title, :description, :state, :htmlUrl, :dueOn,
            :repositoryId, :createdAt, :updatedAt, :lastSyncAt
        )
        ON CONFLICT (number, repository_id) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("nativeId") @Nullable Long nativeId,
            @Param("serverId") Long serverId,
            @Param("number") int number,
            @Param("title") String title,
            @Param("description") @Nullable String description,
            @Param("state") String state,
            @Param("htmlUrl") String htmlUrl,
            @Param("dueOn") @Nullable Instant dueOn,
            @Param("repositoryId") Long repositoryId,
            @Param("createdAt") @Nullable Instant createdAt,
            @Param("updatedAt") @Nullable Instant updatedAt,
            @Param("lastSyncAt") Instant lastSyncAt);

    /**
     * Takes a milestone off every issue and pull request. The database refuses to delete a milestone that work still
     * names.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Sync removes one shared milestone under its source grant")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        WITH issues AS (UPDATE github.issue SET milestone_id = NULL WHERE milestone_id = :milestoneId)
        UPDATE github.pull_request SET milestone_id = NULL WHERE milestone_id = :milestoneId
        """, nativeQuery = true)
    void takeOffWork(@Param("milestoneId") long milestoneId);
}

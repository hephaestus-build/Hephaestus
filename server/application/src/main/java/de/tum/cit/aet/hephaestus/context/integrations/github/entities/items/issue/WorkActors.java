package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who closed work and who asked for a review, as the provider's own event says it. These columns have no other
 * writer: an entity never writes them, so a slower save cannot take a name away again.
 */
@NamedInterface("spi")
@WorkspaceAgnostic("The caller stores an event of the exact mirrored item that it just wrote")
@Transactional(readOnly = true)
public interface WorkActors extends Repository<Issue, Long> {

    /**
     * A close at another moment is another act, so it keeps its own name. A merge names its merger instead. Webhooks
     * can date a close to the second only.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Sync stores who acted on one shared mirror row that it just wrote")
    @Modifying(flushAutomatically = true)
    @Query(value = """
        UPDATE github.issue SET closed_by_id = :closedBy
        WHERE id = :issueId AND state = 'CLOSED'
          AND date_trunc('second', closed_at) = date_trunc('second', CAST(:closedAt AS timestamptz))
          AND closed_by_id IS DISTINCT FROM :closedBy
        """, nativeQuery = true)
    int closedIssue(long issueId, Instant closedAt, long closedBy);

    /** As {@link #closedIssue}, for a pull request that was closed without a merge. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Sync stores who acted on one shared mirror row that it just wrote")
    @Modifying(flushAutomatically = true)
    @Query(value = """
        UPDATE github.pull_request SET closed_by_id = :closedBy
        WHERE id = :pullRequestId AND state = 'CLOSED' AND merged_at IS NULL
          AND date_trunc('second', closed_at) = date_trunc('second', CAST(:closedAt AS timestamptz))
          AND closed_by_id IS DISTINCT FROM :closedBy
        """, nativeQuery = true)
    int closedPullRequest(long pullRequestId, Instant closedAt, long closedBy);

    /** Whether the request of this person still stands and nobody has dated it. */
    @WorkspaceAgnostic("Sync reads who was asked on one shared mirror row that it just wrote")
    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM github.requested_reviewer
          WHERE pull_request_id = :workId AND user_id = :reviewer AND requested_at IS NULL)
        """, nativeQuery = true)
    boolean personUndated(long workId, long reviewer);

    /** As {@link #personUndated}, for a team by the provider's own id. */
    @WorkspaceAgnostic("Sync reads who was asked on one shared mirror row that it just wrote")
    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM github.requested_team r JOIN github.team t ON t.id = r.team_id
          WHERE r.pull_request_id = :workId AND t.server_id = :serverId AND t.native_id = :team
            AND r.requested_at IS NULL)
        """, nativeQuery = true)
    boolean teamUndated(long workId, long serverId, long team);

    /** Only a request that still stands. An older event never replaces a newer one. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Sync stores who acted on one shared mirror row that it just wrote")
    @Modifying(flushAutomatically = true)
    @Query(value = """
        UPDATE github.requested_reviewer SET requested_at = CAST(:requestedAt AS timestamptz), requested_by_id = CAST(:requestedBy AS bigint)
        WHERE pull_request_id = :workId AND user_id = :reviewer
          AND (requested_at IS NULL OR requested_at <= :requestedAt)
        """, nativeQuery = true)
    int requestedPerson(long workId, long reviewer, Instant requestedAt, @Nullable Long requestedBy);

    /** As {@link #requestedPerson}, for a team by the provider's own id. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Sync stores who acted on one shared mirror row that it just wrote")
    @Modifying(flushAutomatically = true)
    @Query(value = """
        UPDATE github.requested_team r SET requested_at = CAST(:requestedAt AS timestamptz), requested_by_id = CAST(:requestedBy AS bigint)
        FROM github.team t
        WHERE r.pull_request_id = :workId AND r.team_id = t.id
          AND t.server_id = :serverId AND t.native_id = :team
          AND (r.requested_at IS NULL OR r.requested_at <= :requestedAt)
        """, nativeQuery = true)
    int requestedTeam(long workId, long serverId, long team, Instant requestedAt, @Nullable Long requestedBy);
}

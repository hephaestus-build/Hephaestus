package de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The queue of emails that wait for a provider's answer. It spans workspaces, because commits are shared rows. */
@Repository
@Transactional(readOnly = true)
public interface CommitIdentityResolutionRepository extends JpaRepository<CommitIdentityResolution, Long> {
    interface CommitRepositoryRow {
        Long getRepositoryId();

        Long getServerId();

        Long getNativeId();
    }

    interface PendingRepository extends CommitRepositoryRow {
        /** Whether an email of this repository waits for no deadline. */
        boolean isDue();

        /** How many emails of this repository are pending. */
        long getEmails();
    }

    interface PendingEmail {
        Long getId();

        Long getCommitId();

        String getSha();

        @Nullable
        String getEmail();

        int getAttempts();

        boolean isDue();
    }

    // A replacement credential can answer pending work without waiting for the old credential's deadline.
    String DUE = """
        (q.deferred_until IS NULL OR q.deferred_until <= clock_timestamp()
            OR NOT public.scm_credential_is_active(q.deferred_connection_id, q.deferred_credentials_generation))
        """;

    /** One entry per pending repository in queue order. A deferral can still be read through another scope. */
    @WorkspaceAgnostic("Instance-wide repair queue over shared commit rows")
    @Query(value = """
        WITH pending_repositories AS (
            SELECT DISTINCT ON (q.repository_id) q.repository_id, q.attempts, q.id,
                   count(*) OVER (PARTITION BY q.repository_id) AS emails,
                   bool_or(
        """ + DUE + """
                   ) OVER (PARTITION BY q.repository_id) AS due
            FROM git.account_question q
            WHERE q.state = 'PENDING'
            ORDER BY q.repository_id, q.attempts, q.id
        )
        SELECT q.repository_id AS repositoryId, r.server_id AS serverId, r.native_id AS nativeId,
               q.due AS due, q.emails AS emails
        FROM pending_repositories q
        JOIN git.repository r ON r.id = q.repository_id
        ORDER BY q.attempts, q.id
        """, nativeQuery = true)
    @Transactional(readOnly = true)
    List<PendingRepository> findPendingRepositories();

    /** @param everyActor also look at committers and co-authors, not only at authors */
    @WorkspaceAgnostic("Finds the shared repositories of a provider whose unlinked people the queue asks about")
    @Query(value = """
        SELECT r.id AS repositoryId, r.server_id AS serverId, r.native_id AS nativeId
        FROM git.repository r
        WHERE r.server_id IN (:serverIds)
          AND EXISTS (
             SELECT 1 FROM git.actor a JOIN git.commit_actor ca ON ca.actor_id = a.id
             WHERE a.repository_id = r.id AND a.email <> '' AND (:everyActor OR ca.role = 'AUTHOR')
               AND NOT EXISTS (SELECT FROM git.actor_account l
                               WHERE l.actor_id = a.id AND l.until IS NULL AND l.user_id IS NOT NULL))
        """, nativeQuery = true)
    @Transactional(readOnly = true)
    List<CommitRepositoryRow> findRepositoriesWithUnlinkedPeople(
            @Param("serverIds") Collection<Long> serverIds, @Param("everyActor") boolean everyActor);

    /**
     * Ask once per email. Only GitHub retries an unanswered question on a newer commit and revisits a negative
     * answer after a day. An operator can stop retries after an undo with an infinite finish time.
     * A shared address can stay on a commit because another actor on it owns the address. Reopen that
     * question only for a different commit, or if a commit with no such owner finished writing later.
     */
    @WorkspaceAgnostic("One question per email of a repository that an active connection monitors")
    @Modifying
    @Transactional
    @Query(value = """
        WITH candidates AS (
            SELECT DISTINCT ON (a.repository_id, a.email) a.repository_id, a.email, a.id AS actor_id, ca.commit_id,
                   bool_and(EXISTS (
                       SELECT FROM git.commit_actor other JOIN git.actor peer ON peer.id=other.actor_id
                       JOIN git.actor_account l ON l.actor_id=peer.id AND l.until IS NULL
                       WHERE other.commit_id=ca.commit_id AND lower(peer.email)=lower(a.email) AND l.user_id IS NOT NULL
                   )) OVER (PARTITION BY a.repository_id, a.email) AS linked
            FROM git.actor a JOIN git.commit_actor ca ON ca.actor_id = a.id
            WHERE a.repository_id IN (:repositoryIds) AND a.email <> ''
              AND (:everyActor OR ca.role = 'AUTHOR')
              AND NOT EXISTS (SELECT FROM git.actor_account l
                              WHERE l.actor_id = a.id AND l.until IS NULL AND l.user_id IS NOT NULL)
            ORDER BY a.repository_id, a.email, ca.commit_id DESC, a.id
        ), due AS (
            SELECT c.*, q.id AS previous
            FROM candidates c LEFT JOIN (
                SELECT q.*, a.email FROM git.account_question q JOIN git.actor a ON a.id = q.actor_id
                WHERE q.repository_id IN (:repositoryIds)
            ) q ON q.repository_id = c.repository_id AND q.email = c.email
            WHERE q.id IS NULL OR (q.finished_at < 'infinity' AND (
                (q.state = 'RESOLVED' AND (q.commit_id <> c.commit_id OR NOT c.linked))
                OR (:everyActor AND q.state = 'NO_ACCOUNT' AND q.finished_at <= :askAgainBefore)
                OR (:everyActor AND q.state = 'UNANSWERED' AND q.commit_id < c.commit_id)))
        ), reopened AS (
            UPDATE git.account_question q SET state = 'PENDING', attempts = 0, finished_at = NULL,
                actor_id = d.actor_id, commit_id = d.commit_id, deferred_until = NULL,
                deferred_connection_id = NULL, deferred_credentials_generation = NULL
            FROM due d WHERE q.id = d.previous AND q.state <> 'PENDING'
            RETURNING q.id
        )
        INSERT INTO git.account_question (repository_id, commit_id, actor_id, state, attempts)
        SELECT repository_id, commit_id, actor_id, 'PENDING', 0 FROM due WHERE previous IS NULL
        ORDER BY repository_id, commit_id ON CONFLICT (actor_id) DO NOTHING
        """, nativeQuery = true)
    int queueUnlinkedPeople(
            @Param("repositoryIds") Collection<Long> repositoryIds,
            @Param("everyActor") boolean everyActor,
            @Param("askAgainBefore") Instant askAgainBefore);

    @WorkspaceAgnostic("Instance-wide repair queue over shared commit rows")
    @Query(value = """
        SELECT q.id AS id, q.commit_id AS commitId, gc.sha AS sha, q.attempts AS attempts,
        """ + DUE + """
               AS due,
               a.email
        FROM git.account_question q
        JOIN git.commit gc ON gc.id = q.commit_id
        JOIN git.actor a ON a.id = q.actor_id
        WHERE q.state = 'PENDING' AND q.repository_id = :repositoryId
          AND (:includeDeferred OR
        """ + DUE + """
        )
        ORDER BY q.attempts, q.id
        LIMIT :limit
        """, nativeQuery = true)
    @Transactional(readOnly = true)
    List<PendingEmail> findPendingEmails(
            @Param("repositoryId") long repositoryId,
            @Param("limit") int limit,
            @Param("includeDeferred") boolean includeDeferred);

    @WorkspaceAgnostic("Lock the questions for one repository and email before its actors")
    @Query(value = """
        SELECT q.id FROM git.account_question q
        WHERE q.repository_id = :repositoryId AND (q.id = :id OR q.actor_id IN
            (SELECT id FROM git.actor WHERE repository_id = :repositoryId AND email = :email))
        ORDER BY q.id FOR UPDATE
        """, nativeQuery = true)
    List<Long> lockQuestionsBesideEmail(
            @Param("id") long id, @Param("repositoryId") long repositoryId, @Param("email") String email);

    @WorkspaceAgnostic("Lock the actors of this repository and email before changing their links")
    @Query(value = """
        SELECT id FROM git.actor WHERE repository_id = :repositoryId AND email = :email
        ORDER BY id FOR NO KEY UPDATE
        """, nativeQuery = true)
    List<Long> lockActorsWithEmail(@Param("repositoryId") long repositoryId, @Param("email") String email);

    @WorkspaceAgnostic("Keyed read of one row of the shared repair queue")
    @Query(value = "SELECT commit_id FROM git.account_question WHERE id = :id", nativeQuery = true)
    @Transactional(readOnly = true)
    Optional<Long> findCommitId(@Param("id") long id);

    /** Provider corrections lock the queue before changing commit links. */
    @WorkspaceAgnostic("Keyed lock of one row of the shared repair queue")
    @Query(
            value = "SELECT id FROM git.account_question WHERE id = :id AND state = 'PENDING' FOR UPDATE",
            nativeQuery = true)
    Optional<Long> lockById(@Param("id") long id);

    @WorkspaceAgnostic("Keyed update of one row of the instance-wide repair queue")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE git.account_question
        SET state = :state, attempts = attempts + 1, finished_at = :at
        WHERE id = :id
        """, nativeQuery = true)
    int finish(@Param("id") long id, @Param("state") String state, @Param("at") Instant at);

    @WorkspaceAgnostic("Keyed update of one row of the instance-wide repair queue")
    @Modifying
    @Transactional
    @Query(value = "UPDATE git.account_question SET attempts = attempts + 1 WHERE id = :id", nativeQuery = true)
    int retryLater(@Param("id") long id);

    /**
     * These emails wait until the deadline, on every server. A throttle spends no attempt. An outage spends one, but never
     * the last: a repository whose reads always fail then goes behind the others of its credential.
     */
    @WorkspaceAgnostic("Keyed update of rows of the instance-wide repair queue")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE git.account_question
        SET deferred_until = :until, deferred_connection_id = :connectionId,
            deferred_credentials_generation = :generation,
            attempts = CASE WHEN :outage THEN GREATEST(attempts, LEAST(attempts + 1, :maxAttempts - 1))
                            ELSE attempts END
        WHERE id IN (:ids) AND state = 'PENDING'
        """, nativeQuery = true)
    int defer(
            @Param("ids") List<Long> ids,
            @Param("connectionId") long connectionId,
            @Param("generation") long generation,
            @Param("until") Instant until,
            @Param("outage") boolean outage,
            @Param("maxAttempts") int maxAttempts);
}

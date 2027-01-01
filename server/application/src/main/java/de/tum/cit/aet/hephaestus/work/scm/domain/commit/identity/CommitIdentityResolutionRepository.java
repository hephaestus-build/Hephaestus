package de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity;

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

        Long getProviderId();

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

    /** The commits of a repository that hold the email in any place. The comparison is that of the correction. */
    String COMMITS_WITH_EMAIL = """
        SELECT held.id FROM git_commit held
        WHERE held.repository_id = :repositoryId AND (held.author_email = :email OR held.committer_email = :email)
        UNION
        SELECT held.id FROM commit_contributor cc JOIN git_commit held ON held.id = cc.commit_id
        WHERE held.repository_id = :repositoryId AND cc.email = :email
        """;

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
            FROM commit_identity_resolution q
            WHERE q.state = 'PENDING'
            ORDER BY q.repository_id, q.attempts, q.id
        )
        SELECT q.repository_id AS repositoryId, r.provider_id AS providerId, r.native_id AS nativeId,
               q.due AS due, q.emails AS emails
        FROM pending_repositories q
        JOIN git_repository r ON r.id = q.repository_id
        ORDER BY q.attempts, q.id
        """, nativeQuery = true)
    @Transactional(readOnly = true)
    List<PendingRepository> findPendingRepositories();

    /** @param everyActor also look at committers and co-authors, not only at authors */
    @WorkspaceAgnostic("Finds the shared repositories of a provider whose unlinked people the queue asks about")
    @Query(value = """
        SELECT r.id AS repositoryId, r.provider_id AS providerId, r.native_id AS nativeId
        FROM git_repository r
        WHERE r.provider_id IN (:providerIds)
          AND (EXISTS (SELECT 1 FROM git_commit c
                       WHERE c.repository_id = r.id AND c.author_id IS NULL AND c.author_email IS NOT NULL)
            OR (:everyActor AND EXISTS (
                       SELECT 1 FROM git_commit c
                       WHERE c.repository_id = r.id AND c.committer_id IS NULL AND c.committer_email IS NOT NULL))
            OR (:everyActor AND EXISTS (
                       SELECT 1 FROM git_commit c JOIN commit_contributor cc ON cc.commit_id = c.id
                       WHERE c.repository_id = r.id AND cc.role = 'CO_AUTHOR' AND cc.user_id IS NULL
                         AND cc.email IS NOT NULL)))
        """, nativeQuery = true)
    @Transactional(readOnly = true)
    List<CommitRepositoryRow> findRepositoriesWithUnlinkedPeople(
            @Param("providerIds") Collection<Long> providerIds, @Param("everyActor") boolean everyActor);

    /**
     * Adds a question for each email of an unlinked person that no question asked about, behind the questions that wait.
     * An earlier question that ended with an account is asked again: the account's other commits are linked, and only the
     * provider can say so for a new one. A commit whose person has no link can keep the email for another person whom it
     * links. Its question is asked again only for a newer commit, or while a commit links nobody beside the email. That
     * one can have a lower id: it was stored first and committed later.
     *
     * <p>No account, or no answer, is final. With {@code everyActor}, "no account" is asked again when it is older than
     * {@code askAgainBefore}, and "no answer" when a newer commit has the email. An operator who undid a correction ends
     * the question with the time {@code infinity}, so it is never asked again.
     */
    @WorkspaceAgnostic("Bound to repositories that an active connection monitors; the queue spans shared commit rows")
    @Modifying
    @Transactional
    @Query(value = """
        WITH held AS (
            SELECT c.repository_id, c.author_email AS email, c.id AS commit_id, 'AUTHOR' AS source,
                   CAST(NULL AS bigint) AS contributor_id
            FROM git_commit c
            WHERE c.repository_id IN (:repositoryIds)
              AND c.author_id IS NULL AND c.author_email IS NOT NULL AND c.author_email <> ''
            UNION ALL
            SELECT c.repository_id, c.committer_email, c.id, 'COMMITTER', NULL
            FROM git_commit c
            WHERE :everyActor AND c.repository_id IN (:repositoryIds)
              AND c.committer_id IS NULL AND c.committer_email IS NOT NULL AND c.committer_email <> ''
            UNION ALL
            SELECT c.repository_id, cc.email, c.id, 'CONTRIBUTOR', cc.id
            FROM git_commit c JOIN commit_contributor cc ON cc.commit_id = c.id
            WHERE :everyActor AND c.repository_id IN (:repositoryIds) AND cc.role = 'CO_AUTHOR'
              AND cc.user_id IS NULL AND cc.email IS NOT NULL AND cc.email <> ''
        ), found AS (
            SELECT h.*,
                   (c.author_id IS NOT NULL AND lower(c.author_email) = lower(h.email)) IS TRUE
                     OR (c.committer_id IS NOT NULL AND lower(c.committer_email) = lower(h.email)) IS TRUE
                     OR EXISTS (SELECT 1 FROM commit_contributor cc
                                WHERE cc.commit_id = c.id AND cc.user_id IS NOT NULL
                                  AND lower(cc.email) = lower(h.email)) AS linked
            FROM held h JOIN git_commit c ON c.id = h.commit_id
        ), unlinked AS (
            SELECT DISTINCT ON (repository_id, email) repository_id, email, commit_id, source, contributor_id,
                   bool_and(linked) OVER (PARTITION BY repository_id, email) AS linked
            FROM found
            ORDER BY repository_id, email, commit_id DESC, source
        ), asked AS (
            SELECT q.id, q.repository_id, q.state, q.commit_id, q.finished_at,
                   CASE q.source WHEN 'AUTHOR' THEN gc.author_email
                                 WHEN 'COMMITTER' THEN gc.committer_email
                                 ELSE cc.email END AS email
            FROM commit_identity_resolution q
            JOIN git_commit gc ON gc.id = q.commit_id
            LEFT JOIN commit_contributor cc ON cc.id = q.contributor_id
            WHERE q.repository_id IN (:repositoryIds)
        ), added AS MATERIALIZED (
            SELECT u.* FROM unlinked u
            WHERE NOT EXISTS (SELECT 1 FROM asked a
                              WHERE a.repository_id = u.repository_id AND a.email = u.email
                                AND CASE WHEN a.state = 'RESOLVED' THEN a.commit_id = u.commit_id AND u.linked
                                         WHEN :everyActor AND a.state = 'NO_ACCOUNT'
                                             THEN a.finished_at > :askAgainBefore
                                         WHEN :everyActor AND a.state = 'UNANSWERED' THEN a.commit_id >= u.commit_id
                                         ELSE TRUE END)
        ), ended AS MATERIALIZED (
            SELECT q.id FROM commit_identity_resolution q
            WHERE q.id IN (SELECT a.id FROM asked a JOIN added n ON n.repository_id = a.repository_id AND n.email = a.email)
            ORDER BY q.id
            FOR UPDATE
        ), replaced AS (
            DELETE FROM commit_identity_resolution q USING ended WHERE q.id = ended.id
        )
        INSERT INTO commit_identity_resolution (repository_id, commit_id, contributor_id, source, state, attempts)
        SELECT repository_id, commit_id, contributor_id, source, 'PENDING', 0
        FROM added ORDER BY repository_id, commit_id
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
               CASE q.source WHEN 'AUTHOR' THEN gc.author_email
                             WHEN 'COMMITTER' THEN gc.committer_email
                             ELSE cc.email END AS email
        FROM commit_identity_resolution q
        JOIN git_commit gc ON gc.id = q.commit_id
        LEFT JOIN commit_contributor cc ON cc.id = q.contributor_id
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

    /**
     * Locks this question and each other question of the commits that hold its email, in the order of their ids. An
     * erasure locks the questions of a commit in this order too, and a deleted contributor row takes its question along.
     */
    @WorkspaceAgnostic("Keyed lock in the shared repair queue, bound to one repository")
    @Query(value = """
        SELECT q.id FROM commit_identity_resolution q
        WHERE q.repository_id = :repositoryId
          AND (q.id = :id OR q.commit_id IN (
        """ + COMMITS_WITH_EMAIL + """
          ))
        ORDER BY q.id
        FOR UPDATE
        """, nativeQuery = true)
    List<Long> lockQuestionsBesideEmail(
            @Param("id") long id, @Param("repositoryId") long repositoryId, @Param("email") String email);

    /** Locks the commits that hold the email, in the order of their ids. Call it after the questions are locked. */
    @WorkspaceAgnostic("Keyed lock of shared commit rows, bound to one repository")
    @Query(value = "SELECT id FROM git_commit WHERE id IN (" + COMMITS_WITH_EMAIL + """
        ) ORDER BY id FOR NO KEY UPDATE
        """, nativeQuery = true)
    List<Long> lockCommitsWithEmail(@Param("repositoryId") long repositoryId, @Param("email") String email);

    @WorkspaceAgnostic("Keyed read of one row of the shared repair queue")
    @Query(value = "SELECT commit_id FROM commit_identity_resolution WHERE id = :id", nativeQuery = true)
    @Transactional(readOnly = true)
    Optional<Long> findCommitId(@Param("id") long id);

    /** Provider corrections lock the queue before changing commit links. */
    @WorkspaceAgnostic("Keyed lock of one row of the shared repair queue")
    @Query(
            value = "SELECT id FROM commit_identity_resolution WHERE id = :id AND state = 'PENDING' FOR UPDATE",
            nativeQuery = true)
    Optional<Long> lockById(@Param("id") long id);

    @WorkspaceAgnostic("Keyed update of one row of the instance-wide repair queue")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE commit_identity_resolution
        SET state = :state, attempts = attempts + 1, finished_at = :at
        WHERE id = :id
        """, nativeQuery = true)
    int finish(@Param("id") long id, @Param("state") String state, @Param("at") Instant at);

    @WorkspaceAgnostic("Keyed update of one row of the instance-wide repair queue")
    @Modifying
    @Transactional
    @Query(value = "UPDATE commit_identity_resolution SET attempts = attempts + 1 WHERE id = :id", nativeQuery = true)
    int retryLater(@Param("id") long id);

    /**
     * These emails wait until the deadline, on every server. A throttle spends no attempt. An outage spends one, but never
     * the last: a repository whose reads always fail then goes behind the others of its credential.
     */
    @WorkspaceAgnostic("Keyed update of rows of the instance-wide repair queue")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE commit_identity_resolution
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

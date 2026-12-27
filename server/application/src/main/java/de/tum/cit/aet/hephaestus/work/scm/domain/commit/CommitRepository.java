package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.RepositoryItemCountProjection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Commits are shared mirror rows: a {@link de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository}
 * can be monitored by several workspaces, and {@code git_commit} has no {@code workspace_id} column. Reads key on
 * {@code repository_id}, which the tenancy check accepts. A write that it refuses names its reason with
 * {@code @WorkspaceAgnostic}.
 */
@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
public interface CommitRepository extends JpaRepository<Commit, Long> {
    Optional<Commit> findByShaAndRepositoryId(String sha, Long repositoryId);

    /**
     * Per-repository commit count for the sync-observability breakdown, batched over every repository of
     * a connection in one grouped query. No join needed — a commit carries {@code repository_id}
     * directly, and {@code idx_git_commit_repository_id} already covers the grouping.
     */
    @Query("SELECT c.repository.id AS repositoryId, COUNT(c) AS itemCount FROM Commit c "
            + "WHERE c.repository.id IN :repositoryIds GROUP BY c.repository.id")
    List<RepositoryItemCountProjection> countGroupedByRepositoryIds(
            @Param("repositoryIds") Collection<Long> repositoryIds);

    boolean existsByShaAndRepositoryId(String sha, Long repositoryId);

    @WorkspaceAgnostic(
            "Commit detail sync replaces the file changes of one shared commit of a repository taken from the sync")
    @Modifying
    @Transactional
    // Hibernate renders joined deletes as correlated EXISTS; resolving the commit once permits the commit_id index.
    @Query("DELETE FROM CommitFileChange f WHERE f.commit.id = "
            + "(SELECT c.id FROM Commit c WHERE c.repository.id = :repositoryId AND c.sha = :sha)")
    void deleteFileChanges(@Param("repositoryId") Long repositoryId, @Param("sha") String sha);

    /**
     * Whether an erasure removed the message of a commit, and with it the file list. A writer of file changes asks this
     * after its upsert: the upsert locks the row, so an erasure waits, and its mark then removes the new file changes.
     */
    @Query("SELECT c.authoredTextErased FROM Commit c WHERE c.repository.id = :repositoryId AND c.sha = :sha")
    boolean isAuthoredTextErased(@Param("repositoryId") Long repositoryId, @Param("sha") String sha);

    /**
     * Removes the erased people whom the provider names on a commit: the message and the file list of an author or a
     * co-author, and the link and email of the author and the committer. The commit's triggers remove what a mark stands
     * for. An author or committer stays if their email is on the commit beside the link of another person who has it on
     * their profile: the provider finds the account by the email, and the email is also that person's.
     */
    @WorkspaceAgnostic("GitHub names an erased person on one stored commit of a shared repository")
    @Modifying
    @Transactional
    @Query(value = """
        WITH named AS MATERIALIZED (
            SELECT :author AND NOT EXISTS (
                SELECT 1 FROM "user" u
                WHERE lower(btrim(u.email)) = lower(btrim(git_commit.author_email)) AND btrim(u.email) <> ''
                  AND NOT public.person_identity_erased(u.provider_id, CAST(u.native_id AS text), '')
                  AND (u.id = git_commit.author_id
                    OR (u.id = git_commit.committer_id
                        AND lower(git_commit.committer_email) = lower(git_commit.author_email))
                    OR EXISTS (
                      SELECT 1 FROM commit_contributor cc
                      WHERE cc.commit_id = git_commit.id AND cc.user_id = u.id
                        AND lower(cc.email) = lower(git_commit.author_email)))) AS author,
              :committer AND NOT EXISTS (
                SELECT 1 FROM "user" u
                WHERE lower(btrim(u.email)) = lower(btrim(git_commit.committer_email)) AND btrim(u.email) <> ''
                  AND NOT public.person_identity_erased(u.provider_id, CAST(u.native_id AS text), '')
                  AND ((u.id = git_commit.author_id
                        AND lower(git_commit.author_email) = lower(git_commit.committer_email))
                    OR u.id = git_commit.committer_id
                    OR EXISTS (
                      SELECT 1 FROM commit_contributor cc
                      WHERE cc.commit_id = git_commit.id AND cc.user_id = u.id
                        AND lower(cc.email) = lower(git_commit.committer_email)))) AS committer
            FROM git_commit WHERE git_commit.id = :commitId)
        UPDATE git_commit SET
            authored_text_erased = authored_text_erased OR named.author OR :coAuthor,
            author_erased = author_erased OR named.author,
            committer_erased = committer_erased OR named.committer
        FROM named WHERE git_commit.id = :commitId
        """, nativeQuery = true)
    void markErased(
            @Param("commitId") long commitId,
            @Param("author") boolean author,
            @Param("coAuthor") boolean coAuthor,
            @Param("committer") boolean committer);

    @Query(
            "SELECT c.sha FROM Commit c WHERE c.repository.id = :repositoryId AND c.sha IN :shas AND c.gitDetailsCapturedAt IS NOT NULL")
    Set<String> findGitDetailsCapturedShas(@Param("repositoryId") Long repositoryId, @Param("shas") List<String> shas);

    /** Distinct author emails on commits with no linked user yet ({@code author_id IS NULL}). */
    @Query(value = """
        SELECT DISTINCT gc.author_email FROM git_commit gc
        WHERE gc.repository_id = :repositoryId AND gc.author_id IS NULL AND gc.author_email IS NOT NULL
        """, nativeQuery = true)
    List<String> findDistinctUnresolvedAuthorEmailsByRepositoryId(@Param("repositoryId") Long repositoryId);

    /**
     * The numbers of the merge requests updated before {@code before}, of those that are open or were updated since
     * {@code since}, that hold a commit with no linked author, or that hold more commits than are linked to them. An
     * unlinked commit can have an author whom nobody asked for: it was stored after the merge request was last read. The
     * head counts by itself, because the links to the commits that a force push replaced stay.
     */
    @WorkspaceAgnostic("Names the merge requests of one shared repository that its sync asks the provider about")
    @Query(value = """
        SELECT CAST(i.number AS text) FROM issue i
        WHERE i.repository_id = :repositoryId AND i.issue_type = 'PULL_REQUEST' AND i.deleted_at IS NULL
          AND i.updated_at < :before AND (i.state = 'OPEN' OR i.updated_at >= :since)
          AND (i.commits > (SELECT COUNT(*) FROM commit_pull_request cp WHERE cp.pull_request_id = i.id)
            OR EXISTS (
              SELECT 1 FROM commit_pull_request cp JOIN git_commit gc ON gc.id = cp.commit_id
              WHERE cp.pull_request_id = i.id AND gc.author_id IS NULL
            ) OR EXISTS (
              SELECT 1 FROM git_commit head
              WHERE head.repository_id = i.repository_id AND head.sha = i.head_ref_oid AND head.author_id IS NULL
            ))
        ORDER BY i.updated_at DESC
        """, nativeQuery = true)
    List<String> findMergeRequestsWithUnlinkedAuthors(
            @Param("repositoryId") Long repositoryId, @Param("since") Instant since, @Param("before") Instant before);

    /** Distinct committer emails on commits with no linked user yet ({@code committer_id IS NULL}). */
    @Query(value = """
        SELECT DISTINCT gc.committer_email FROM git_commit gc
        WHERE gc.repository_id = :repositoryId AND gc.committer_id IS NULL AND gc.committer_email IS NOT NULL
        """, nativeQuery = true)
    List<String> findDistinctUnresolvedCommitterEmailsByRepositoryId(@Param("repositoryId") Long repositoryId);

    /**
     * Whether the person a provider names by its own user id for this commit is erased (#6189). The id is read on the
     * provider of the commit's repository, as {@link CommitContributorRepository#upsertContributorByNativeUserId}
     * resolves it; null when the commit is gone.
     */
    @WorkspaceAgnostic("The commit mirror checks its contributor within the provider of its stored repository")
    @Query(value = """
        SELECT public.person_identity_erased(r.provider_id, CAST(:nativeUserId AS text), '')
        FROM git_commit c JOIN repository r ON r.id = c.repository_id
        WHERE c.id = :commitId
        """, nativeQuery = true)
    @Nullable
    Boolean nativeUserErased(@Param("commitId") long commitId, @Param("nativeUserId") long nativeUserId);

    /** The provider of a stored commit's repository; null when the commit is gone. */
    @WorkspaceAgnostic("The commit mirror reads the provider of one stored commit's repository")
    @Query(value = """
        SELECT r.provider_id FROM git_commit c JOIN repository r ON r.id = c.repository_id WHERE c.id = :commitId
        """, nativeQuery = true)
    @Nullable
    Long providerIdOfCommit(@Param("commitId") long commitId);

    /** Sets {@code author_id} only where still NULL, so a concurrent resolver's write is never clobbered. */
    @WorkspaceAgnostic("Author resolution links the commits of one shared repository to the user an email resolves to")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE git_commit SET author_id = :authorId, updated_at = NOW()
        WHERE repository_id = :repositoryId AND author_id IS NULL AND author_email = :email
          AND NOT public.scm_user_erased(CAST(:authorId AS bigint))
        """, nativeQuery = true)
    int bulkUpdateAuthorIdByEmail(
            @Param("email") String email,
            @Param("repositoryId") Long repositoryId,
            @Param("authorId") @Nullable Long authorId);

    /** Sets {@code committer_id} only where still NULL, so a concurrent resolver's write is never clobbered. */
    @WorkspaceAgnostic("Author resolution links the commits of one shared repository to the user an email resolves to")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE git_commit SET committer_id = :committerId, updated_at = NOW()
        WHERE repository_id = :repositoryId AND committer_id IS NULL AND committer_email = :email
          AND NOT public.scm_user_erased(CAST(:committerId AS bigint))
        """, nativeQuery = true)
    int bulkUpdateCommitterIdByEmail(
            @Param("email") String email,
            @Param("repositoryId") Long repositoryId,
            @Param("committerId") @Nullable Long committerId);

    /** A stored email cannot refill a link while the provider clears it. Lock its queue row before the commit. */
    @WorkspaceAgnostic("Stored-email resolution is bound to one shared repository")
    @Modifying
    @Transactional
    @Query(value = """
        WITH answers AS MATERIALIZED (
            SELECT q.state FROM commit_identity_resolution q
            JOIN git_commit representative ON representative.id = q.commit_id
            LEFT JOIN commit_contributor contributor ON contributor.id = q.contributor_id
            WHERE q.repository_id = :repositoryId
              AND CASE q.source WHEN 'AUTHOR' THEN representative.author_email
                                WHEN 'COMMITTER' THEN representative.committer_email
                                ELSE contributor.email END = :email
            ORDER BY q.id
            FOR UPDATE OF q
        )
        UPDATE git_commit SET author_id = :userId, updated_at = NOW()
        WHERE repository_id = :repositoryId AND author_id IS NULL AND author_email = :email
          AND NOT EXISTS (SELECT 1 FROM answers WHERE state IN ('RESOLVED', 'NO_ACCOUNT'))
          AND NOT public.scm_user_erased(CAST(:userId AS bigint))
        """, nativeQuery = true)
    int bulkUpdateAuthorIdFromStoredEmail(
            @Param("email") String email, @Param("repositoryId") Long repositoryId, @Param("userId") Long userId);

    /** A stored email cannot refill a link while the provider clears it. Lock its queue row before the commit. */
    @WorkspaceAgnostic("Stored-email resolution is bound to one shared repository")
    @Modifying
    @Transactional
    @Query(value = """
        WITH answers AS MATERIALIZED (
            SELECT q.state FROM commit_identity_resolution q
            JOIN git_commit representative ON representative.id = q.commit_id
            LEFT JOIN commit_contributor contributor ON contributor.id = q.contributor_id
            WHERE q.repository_id = :repositoryId
              AND CASE q.source WHEN 'AUTHOR' THEN representative.author_email
                                WHEN 'COMMITTER' THEN representative.committer_email
                                ELSE contributor.email END = :email
            ORDER BY q.id
            FOR UPDATE OF q
        )
        UPDATE git_commit SET committer_id = :userId, updated_at = NOW()
        WHERE repository_id = :repositoryId AND committer_id IS NULL AND committer_email = :email
          AND NOT EXISTS (SELECT 1 FROM answers WHERE state IN ('RESOLVED', 'NO_ACCOUNT'))
          AND NOT public.scm_user_erased(CAST(:userId AS bigint))
        """, nativeQuery = true)
    int bulkUpdateCommitterIdFromStoredEmail(
            @Param("email") String email, @Param("repositoryId") Long repositoryId, @Param("userId") Long userId);

    /**
     * Find one representative SHA per unresolved email for GraphQL author lookup.
     * Returns pairs of (email, sha) where author_id or committer_id is NULL.
     * Uses DISTINCT ON to pick exactly one SHA per email efficiently. Each branch reads the mirror by its repository
     * directly, so the tenancy guard sees the monitored scope that keys it (ADR 0077).
     */
    @Query(value = """
        SELECT DISTINCT ON (gc.author_email) gc.author_email AS email, gc.sha AS sha
        FROM git_commit gc
        WHERE gc.repository_id = :repositoryId
          AND gc.author_id IS NULL
          AND gc.author_email IS NOT NULL
        UNION ALL
        SELECT DISTINCT ON (gc.committer_email) gc.committer_email AS email, gc.sha AS sha
        FROM git_commit gc
        WHERE gc.repository_id = :repositoryId
          AND gc.committer_id IS NULL
          AND gc.committer_email IS NOT NULL
        """, nativeQuery = true)
    List<Object[]> findRepresentativeShasByUnresolvedEmail(@Param("repositoryId") Long repositoryId);

    /**
     * Upsert a commit by SHA and repository_id.
     * <p>
     * On conflict (same SHA in same repository), updates the mutable fields. {@code COALESCE} keeps an
     * existing value where the caller passes null, because an API payload carries less
     * than JGit. What JGit captured — {@code git_details_captured_at} set — is never
     * overwritten by a lesser source: the message, the timestamps and the statistics stay.
     * A push has its own statement, {@link #upsertPushedCommit}.
     * Existing actor links take precedence over the stored-email match supplied by commit capture.
     * Only provider resolution may replace a linked actor.
     * Read counts from the nullable parameters on update. The insert has already converted missing counts to zero.
     * The database marks a proposed row that links an erased person, and empties its message. The update takes the
     * mark, and the mark then empties the stored message. A stored-email match to an erased person sets a mark
     * only where no actor is linked. The trigger marks a stored link that itself names an erased person.
     * So read the message from the parameters on update: a commit that takes no mark needs it, and a capture brings it
     * only once.
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO git_commit (sha, message, message_body, html_url, authored_at, committed_at,
            additions, deletions, changed_files, last_sync_at, created_at, updated_at,
            repository_id, author_id, committer_id, author_email, committer_email, git_details_captured_at)
        VALUES (:sha, :message, :messageBody, :htmlUrl, :authoredAt, :committedAt,
            COALESCE(:additions, 0), COALESCE(:deletions, 0), COALESCE(:changedFiles, 0),
            :lastSyncAt, NOW(), NOW(),
            :repositoryId, :authorId, :committerId, :authorEmail, :committerEmail, :gitDetailsCapturedAt)
        ON CONFLICT (sha, repository_id) DO UPDATE SET
            message = CASE WHEN git_commit.git_details_captured_at IS NOT NULL THEN git_commit.message
                ELSE :message END,
            message_body = COALESCE(:messageBody, git_commit.message_body),
            html_url = COALESCE(EXCLUDED.html_url, git_commit.html_url),
            authored_at = CASE WHEN git_commit.git_details_captured_at IS NOT NULL THEN git_commit.authored_at
                ELSE EXCLUDED.authored_at END,
            committed_at = CASE WHEN git_commit.git_details_captured_at IS NOT NULL THEN git_commit.committed_at
                ELSE EXCLUDED.committed_at END,
            additions = CASE WHEN git_commit.git_details_captured_at IS NOT NULL THEN git_commit.additions
                ELSE COALESCE(:additions, git_commit.additions) END,
            deletions = CASE WHEN git_commit.git_details_captured_at IS NOT NULL THEN git_commit.deletions
                ELSE COALESCE(:deletions, git_commit.deletions) END,
            changed_files = CASE WHEN git_commit.git_details_captured_at IS NOT NULL THEN git_commit.changed_files
                ELSE COALESCE(:changedFiles, git_commit.changed_files) END,
            last_sync_at = EXCLUDED.last_sync_at,
            updated_at = NOW(),
            author_id = CASE WHEN :fromStoredEmail THEN COALESCE(git_commit.author_id, EXCLUDED.author_id)
                ELSE COALESCE(EXCLUDED.author_id, git_commit.author_id) END,
            committer_id = CASE WHEN :fromStoredEmail THEN COALESCE(git_commit.committer_id, EXCLUDED.committer_id)
                ELSE COALESCE(EXCLUDED.committer_id, git_commit.committer_id) END,
            author_email = COALESCE(EXCLUDED.author_email, git_commit.author_email),
            committer_email = COALESCE(EXCLUDED.committer_email, git_commit.committer_email),
            git_details_captured_at = COALESCE(EXCLUDED.git_details_captured_at, git_commit.git_details_captured_at),
            author_erased = git_commit.author_erased OR (EXCLUDED.author_erased
                AND (NOT :fromStoredEmail OR git_commit.author_id IS NULL)),
            committer_erased = git_commit.committer_erased OR (EXCLUDED.committer_erased
                AND (NOT :fromStoredEmail OR git_commit.committer_id IS NULL))
        """, nativeQuery = true)
    void upsertCommit(
            @Param("sha") String sha,
            @Param("message") String message,
            @Param("messageBody") @Nullable String messageBody,
            @Param("htmlUrl") @Nullable String htmlUrl,
            @Param("authoredAt") @Nullable Instant authoredAt,
            @Param("committedAt") @Nullable Instant committedAt,
            @Param("additions") @Nullable Integer additions,
            @Param("deletions") @Nullable Integer deletions,
            @Param("changedFiles") @Nullable Integer changedFiles,
            @Param("lastSyncAt") Instant lastSyncAt,
            @Param("repositoryId") Long repositoryId,
            @Param("authorId") @Nullable Long authorId,
            @Param("committerId") @Nullable Long committerId,
            @Param("authorEmail") @Nullable String authorEmail,
            @Param("committerEmail") @Nullable String committerEmail,
            @Param("gitDetailsCapturedAt") @Nullable Instant gitDetailsCapturedAt,
            @Param("fromStoredEmail") boolean fromStoredEmail);

    /**
     * Stores a commit as a push delivery describes it. A push can arrive after the sync or the Git capture of the same
     * commit, and it carries less, so on a conflict it fills empty values and replaces none. The exception is an actor
     * link: the push names the actor's login, which is better evidence than the stored email match.
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO git_commit (sha, message, message_body, html_url, authored_at, committed_at,
            additions, deletions, changed_files, last_sync_at, created_at, updated_at,
            repository_id, author_id, committer_id, author_email, committer_email)
        VALUES (:#{#commit.sha()}, COALESCE(CAST(:#{#commit.message()} AS text), ''),
            CAST(:#{#commit.messageBody()} AS text), CAST(:#{#commit.htmlUrl()} AS text),
            CAST(:#{#commit.authoredAt()} AS timestamptz), CAST(:#{#commit.committedAt()} AS timestamptz),
            0, 0, :changedFiles, :now, NOW(), NOW(), :#{#commit.repositoryId()},
            CAST(:#{#commit.author().userId()} AS bigint), CAST(:#{#commit.committer().userId()} AS bigint),
            CAST(:#{#commit.author().email()} AS text), CAST(:#{#commit.committer().email()} AS text))
        ON CONFLICT (sha, repository_id) DO UPDATE SET
            message = CASE WHEN git_commit.message = '' AND git_commit.git_details_captured_at IS NULL
                THEN EXCLUDED.message ELSE git_commit.message END,
            message_body = COALESCE(git_commit.message_body, EXCLUDED.message_body),
            html_url = COALESCE(git_commit.html_url, EXCLUDED.html_url),
            changed_files = CASE WHEN git_commit.changed_files = 0 AND git_commit.git_details_captured_at IS NULL
                THEN EXCLUDED.changed_files ELSE git_commit.changed_files END,
            last_sync_at = EXCLUDED.last_sync_at,
            updated_at = NOW(),
            author_id = COALESCE(EXCLUDED.author_id, git_commit.author_id),
            committer_id = COALESCE(EXCLUDED.committer_id, git_commit.committer_id),
            author_email = COALESCE(git_commit.author_email, EXCLUDED.author_email),
            committer_email = COALESCE(git_commit.committer_email, EXCLUDED.committer_email),
            author_erased = git_commit.author_erased OR EXCLUDED.author_erased,
            committer_erased = git_commit.committer_erased OR EXCLUDED.committer_erased
        """, nativeQuery = true)
    void upsertPushedCommit(
            @Param("commit") CommitObservation commit,
            @Param("changedFiles") int changedFiles,
            @Param("now") Instant now);

    /** A sync checks one batch of older commits. A webhook leaves that work to the sync. */
    default List<String> findShasForMetadata(Long repositoryId, int legacyLimit) {
        List<String> due = findPendingAndFailedShas(repositoryId);
        if (legacyLimit == 0) return due;
        var shas = new ArrayList<>(due);
        shas.addAll(findOlderShasForMetadata(repositoryId, legacyLimit));
        return shas;
    }

    @Query(value = """
        SELECT gc.sha FROM git_commit gc
        WHERE gc.repository_id = :repositoryId AND gc.metadata_state IN ('PENDING', 'FAILED')
        ORDER BY CASE WHEN gc.metadata_state = 'PENDING' THEN 0 ELSE 1 END, gc.id DESC
        """, nativeQuery = true)
    List<String> findPendingAndFailedShas(@Param("repositoryId") Long repositoryId);

    @Query(value = """
        SELECT gc.sha FROM git_commit gc
        WHERE gc.repository_id = :repositoryId AND gc.metadata_state IS NULL
          AND gc.git_details_captured_at IS NOT NULL AND gc.message <> ''
          AND NOT gc.authored_text_erased AND NOT gc.author_erased AND NOT gc.committer_erased
          AND gc.sha ~ '^[0-9a-f]{40}$'
        ORDER BY gc.id DESC LIMIT :legacyLimit
        """, nativeQuery = true)
    List<String> findOlderShasForMetadata(
            @Param("repositoryId") Long repositoryId, @Param("legacyLimit") int legacyLimit);

    /** A concurrent webhook or sync that fails must not reopen a finished commit. */
    @WorkspaceAgnostic("GitHub sync records the result for the requested SHAs within one shared repository")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE git_commit SET metadata_state = :#{#state.name()}
        WHERE repository_id = :repositoryId AND sha IN (:shas)
          AND (metadata_state IS NULL OR metadata_state IN ('PENDING', 'FAILED'))
        """, nativeQuery = true)
    void recordMetadataState(
            @Param("repositoryId") Long repositoryId,
            @Param("shas") List<String> shas,
            @Param("state") Commit.MetadataState state);

    /** Links a commit to pull requests by PR number within the same repository. Idempotent ({@code ON CONFLICT DO NOTHING}). */
    @WorkspaceAgnostic("Commit sync resolves the stored commit and its repository before linking mirror rows")
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO commit_pull_request (commit_id, pull_request_id)
        SELECT :commitId, i.id
        FROM issue i
        WHERE i.repository_id = :repositoryId
          AND i.number IN (:prNumbers)
          AND NOT i.retired
          AND i.issue_type = 'PULL_REQUEST'
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    void linkCommitToPullRequests(
            @Param("commitId") Long commitId,
            @Param("repositoryId") Long repositoryId,
            @Param("prNumbers") List<Integer> prNumbers);

    /**
     * Link a merge request by its native ID to commits by SHA within the same repository.
     * <p>
     * Used where the provider lists the commits of a merge request: the GitLab commit↔MR linker
     * ({@code Project.mergeRequests { commitsWithoutMergeCommits { sha } }}) and GitHub's commit list of a pull
     * request — the inverse of {@link #linkCommitToPullRequests}.
     * <p>
     * Idempotent: {@code ON CONFLICT DO NOTHING} skips pairs that are already
     * linked. Returns the number of rows inserted.
     */
    @WorkspaceAgnostic("Merge request sync links mirror rows by one provider repository and its commit SHAs")
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO commit_pull_request (commit_id, pull_request_id)
        SELECT gc.id, i.id
        FROM git_commit gc
        JOIN issue i ON i.repository_id = gc.repository_id
        JOIN repository r ON r.id = gc.repository_id
        WHERE gc.repository_id = :repositoryId
          AND gc.sha IN (:shas)
          AND i.provider_id = r.provider_id
          AND i.native_id = :nativeId
          AND i.deleted_at IS NULL
          AND i.issue_type = 'PULL_REQUEST'
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    int linkPullRequestToCommits(
            @Param("repositoryId") Long repositoryId,
            @Param("nativeId") long nativeId,
            @Param("shas") List<String> shas);

    /**
     * Bulk-update enrichment metadata fields on a commit.
     * <p>
     * Uses {@code COALESCE} so that NULL parameters preserve existing database values.
     * This ensures webhook-delivered data is not overwritten with NULLs if the
     * GraphQL response omits a field.
     */
    @WorkspaceAgnostic("Commit enrichment writes provider metadata to one shared commit found through the sync")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE git_commit SET
            additions = COALESCE(:additions, git_commit.additions),
            deletions = COALESCE(:deletions, git_commit.deletions),
            changed_files = COALESCE(:changedFiles, git_commit.changed_files),
            authored_at = COALESCE(:authoredAt, git_commit.authored_at),
            committed_at = COALESCE(:committedAt, git_commit.committed_at),
            message = COALESCE(:message, git_commit.message),
            message_body = COALESCE(:messageBody, git_commit.message_body),
            html_url = COALESCE(:htmlUrl, git_commit.html_url),
            signature_valid = COALESCE(:signatureValid, git_commit.signature_valid),
            authored_by_committer = COALESCE(:authoredByCommitter, git_commit.authored_by_committer),
            committed_via_web = COALESCE(:committedViaWeb, git_commit.committed_via_web),
            parent_count = COALESCE(:parentCount, git_commit.parent_count),
            signature_state = COALESCE(:signatureState, git_commit.signature_state),
            signature_was_signed_by_github = COALESCE(:signatureWasSignedByGitHub, git_commit.signature_was_signed_by_github),
            parent_shas = COALESCE(:parentShas, git_commit.parent_shas),
            status_check_rollup_state = COALESCE(:statusCheckRollupState, git_commit.status_check_rollup_state),
            on_behalf_of_login = COALESCE(:onBehalfOfLogin, git_commit.on_behalf_of_login),
            updated_at = NOW()
        WHERE git_commit.id = :commitId
        """, nativeQuery = true)
    void updateEnrichmentMetadata(
            @Param("commitId") Long commitId,
            @Param("additions") @Nullable Integer additions,
            @Param("deletions") @Nullable Integer deletions,
            @Param("changedFiles") @Nullable Integer changedFiles,
            @Param("authoredAt") @Nullable Instant authoredAt,
            @Param("committedAt") @Nullable Instant committedAt,
            @Param("message") @Nullable String message,
            @Param("messageBody") @Nullable String messageBody,
            @Param("htmlUrl") @Nullable String htmlUrl,
            @Param("signatureValid") @Nullable Boolean signatureValid,
            @Param("authoredByCommitter") @Nullable Boolean authoredByCommitter,
            @Param("committedViaWeb") @Nullable Boolean committedViaWeb,
            @Param("parentCount") @Nullable Integer parentCount,
            @Param("signatureState") @Nullable String signatureState,
            @Param("signatureWasSignedByGitHub") @Nullable Boolean signatureWasSignedByGitHub,
            @Param("parentShas") @Nullable String parentShas,
            @Param("statusCheckRollupState") @Nullable String statusCheckRollupState,
            @Param("onBehalfOfLogin") @Nullable String onBehalfOfLogin);

    /**
     * Populate parent metadata ({@code parent_count}, {@code parent_shas}) for a
     * single commit.
     * <p>
     * Uses {@code COALESCE} for {@code parent_shas} so a null parameter preserves
     * an existing value. {@code parent_count} is always written when non-null,
     * allowing the enrichment to recompute when the GitLab API reports a different
     * parent list (rare, but possible with force pushes).
     * <p>
     * This complements {@link #upsertCommit}, which does not accept parent fields
     * — the GitLab REST commit list endpoint exposes {@code parent_ids}, so we
     * backfill immediately after the upsert to keep the commit path atomic-enough
     * from a single caller's point of view while keeping {@code upsertCommit}'s
     * parameter surface small.
     */
    @WorkspaceAgnostic("GitLab commit sync writes parent shas to one shared commit of a repository from the sync")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE git_commit SET
            parent_count = COALESCE(:parentCount, git_commit.parent_count),
            parent_shas = COALESCE(:parentShas, git_commit.parent_shas),
            updated_at = NOW()
        WHERE repository_id = :repositoryId AND sha = :sha
        """, nativeQuery = true)
    int updateParentMetadataBySha(
            @Param("repositoryId") Long repositoryId,
            @Param("sha") String sha,
            @Param("parentCount") @Nullable Integer parentCount,
            @Param("parentShas") @Nullable String parentShas);
}

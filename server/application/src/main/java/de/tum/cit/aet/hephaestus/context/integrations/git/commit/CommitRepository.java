package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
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
 * Commits are shared mirror rows: a repository
 * can be monitored by several workspaces, and {@code git.commit} has no {@code workspace_id} column. Reads key on
 * {@code repository_id}, which the tenancy check accepts. A write that it refuses names its reason with
 * {@code @WorkspaceAgnostic}.
 */
@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
@Transactional(readOnly = true)
public interface CommitRepository extends JpaRepository<Commit, Long>, CommitAdmission {
    Optional<Commit> findByShaAndRepositoryId(String sha, Long repositoryId);

    boolean existsByShaAndRepositoryId(String sha, Long repositoryId);

    @WorkspaceAgnostic(
            "Commit detail sync replaces the file changes of one shared commit of a repository taken from the sync")
    @Modifying
    @Transactional
    // Hibernate renders joined deletes as correlated EXISTS; resolving the commit once permits the commit_id index.
    @Query("DELETE FROM CommitFileChange f WHERE f.commit.id = "
            + "(SELECT c.id FROM Commit c WHERE c.repositoryId = :repositoryId AND c.sha = :sha)")
    void deleteFileChanges(@Param("repositoryId") Long repositoryId, @Param("sha") String sha);

    /**
     * Whether an erasure removed the message of a commit, and with it the file list. A writer of file changes asks this
     * after its upsert: the upsert locks the row, so an erasure waits, and its mark then removes the new file changes.
     */
    @Query("SELECT c.authoredTextErased FROM Commit c WHERE c.repositoryId = :repositoryId AND c.sha = :sha")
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
                SELECT 1 FROM provider_user u
                WHERE lower(btrim(u.email)) = lower(btrim(git.commit.author_email)) AND btrim(u.email) <> ''
                  AND NOT public.person_identity_erased(u.server_id, u.provider_user_key, '')
                  AND (u.id = git.commit.author_id
                    OR (u.id = git.commit.committer_id
                        AND lower(git.commit.committer_email) = lower(git.commit.author_email))
                    OR EXISTS (
                      SELECT 1 FROM commit_contributor cc
                      WHERE cc.commit_id = git.commit.id AND cc.user_id = u.id
                        AND lower(cc.email) = lower(git.commit.author_email)))) AS author,
              :committer AND NOT EXISTS (
                SELECT 1 FROM provider_user u
                WHERE lower(btrim(u.email)) = lower(btrim(git.commit.committer_email)) AND btrim(u.email) <> ''
                  AND NOT public.person_identity_erased(u.server_id, u.provider_user_key, '')
                  AND ((u.id = git.commit.author_id
                        AND lower(git.commit.author_email) = lower(git.commit.committer_email))
                    OR u.id = git.commit.committer_id
                    OR EXISTS (
                      SELECT 1 FROM commit_contributor cc
                      WHERE cc.commit_id = git.commit.id AND cc.user_id = u.id
                        AND lower(cc.email) = lower(git.commit.committer_email)))) AS committer
            FROM git.commit WHERE git.commit.id = :commitId)
        UPDATE git.commit SET
            authored_text_erased = authored_text_erased OR named.author OR :coAuthor,
            author_erased = author_erased OR named.author,
            committer_erased = committer_erased OR named.committer
        FROM named WHERE git.commit.id = :commitId
        """, nativeQuery = true)
    void markErased(
            @Param("commitId") long commitId,
            @Param("author") boolean author,
            @Param("coAuthor") boolean coAuthor,
            @Param("committer") boolean committer);

    @Query(
            "SELECT c.sha FROM Commit c WHERE c.repositoryId = :repositoryId AND c.sha IN :shas AND c.gitDetailsCapturedAt IS NOT NULL")
    Set<String> findGitDetailsCapturedShas(@Param("repositoryId") Long repositoryId, @Param("shas") List<String> shas);

    /**
     * Whether the person a provider names by its own user id for this commit is erased (#6189). The id is read on the
     * provider of the commit's repository, as {@link CommitContributorRepository#upsertContributorByNativeUserId}
     * resolves it; null when the commit is gone.
     */
    @WorkspaceAgnostic("The commit mirror checks its contributor within the provider of its stored repository")
    @Query(value = """
        SELECT public.person_identity_erased(r.server_id, CAST(:nativeUserId AS text), '')
        FROM git.commit c JOIN git.repository r ON r.id = c.repository_id
        WHERE c.id = :commitId
        """, nativeQuery = true)
    @Nullable
    Boolean nativeUserErased(@Param("commitId") long commitId, @Param("nativeUserId") long nativeUserId);

    /** The provider of a stored commit's repository; null when the commit is gone. */
    @WorkspaceAgnostic("The commit mirror reads the provider of one stored commit's repository")
    @Query(value = """
        SELECT r.server_id FROM git.commit c JOIN git.repository r ON r.id = c.repository_id WHERE c.id = :commitId
        """, nativeQuery = true)
    @Nullable
    Long serverIdOfCommit(@Param("commitId") long commitId);

    /** Sets {@code author_id} only where still NULL, so a concurrent resolver's write is never clobbered. */
    @WorkspaceAgnostic("Author resolution links the commits of one shared repository to the user an email resolves to")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE git.commit SET author_id = :authorId, updated_at = NOW()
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
        UPDATE git.commit SET committer_id = :committerId, updated_at = NOW()
        WHERE repository_id = :repositoryId AND committer_id IS NULL AND committer_email = :email
          AND NOT public.scm_user_erased(CAST(:committerId AS bigint))
        """, nativeQuery = true)
    int bulkUpdateCommitterIdByEmail(
            @Param("email") String email,
            @Param("repositoryId") Long repositoryId,
            @Param("committerId") @Nullable Long committerId);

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
    @Transactional
    default void upsertCommit(
            String sha,
            String message,
            @Nullable String messageBody,
            @Nullable Instant authoredAt,
            @Nullable Instant committedAt,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles,
            Instant lastSyncAt,
            Long repositoryId,
            @Nullable Long authorId,
            @Nullable Long committerId,
            @Nullable String authorEmail,
            @Nullable String committerEmail,
            @Nullable Instant gitDetailsCapturedAt,
            boolean fromStoredEmail) {
        writeCommit(
                sha,
                message,
                messageBody,
                authoredAt,
                committedAt,
                additions,
                deletions,
                changedFiles,
                lastSyncAt,
                repositoryId,
                authorId,
                committerId,
                authorEmail,
                committerEmail,
                gitDetailsCapturedAt,
                fromStoredEmail,
                marks(repositoryId, authorEmail, committerEmail, message, messageBody));
    }

    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO git.commit AS stored (author_erased, committer_erased, authored_text_erased, sha, message, message_body, authored_at, committed_at,
            additions, deletions, changed_files, last_sync_at, created_at, updated_at,
            repository_id, author_id, committer_id, author_email, committer_email, git_details_captured_at)
        VALUES (:#{#marks.author()}, :#{#marks.committer()}, :#{#marks.coAuthor()},
            :sha, :message, :messageBody, :authoredAt, :committedAt,
            COALESCE(:additions, 0), COALESCE(:deletions, 0), COALESCE(:changedFiles, 0),
            :lastSyncAt, NOW(), NOW(),
            :repositoryId, :authorId, :committerId, :authorEmail, :committerEmail, :gitDetailsCapturedAt)
        ON CONFLICT (sha, repository_id) DO UPDATE SET
            authored_text_erased = stored.authored_text_erased OR :#{#marks.coAuthor()},
            message = CASE WHEN stored.git_details_captured_at IS NOT NULL THEN stored.message
                ELSE :message END,
            message_body = COALESCE(:messageBody, stored.message_body),
            authored_at = CASE WHEN stored.git_details_captured_at IS NOT NULL THEN stored.authored_at
                ELSE EXCLUDED.authored_at END,
            committed_at = CASE WHEN stored.git_details_captured_at IS NOT NULL THEN stored.committed_at
                ELSE EXCLUDED.committed_at END,
            additions = CASE WHEN stored.git_details_captured_at IS NOT NULL THEN stored.additions
                ELSE COALESCE(:additions, stored.additions) END,
            deletions = CASE WHEN stored.git_details_captured_at IS NOT NULL THEN stored.deletions
                ELSE COALESCE(:deletions, stored.deletions) END,
            changed_files = CASE WHEN stored.git_details_captured_at IS NOT NULL THEN stored.changed_files
                ELSE COALESCE(:changedFiles, stored.changed_files) END,
            last_sync_at = EXCLUDED.last_sync_at,
            updated_at = NOW(),
            author_id = CASE WHEN :fromStoredEmail THEN COALESCE(stored.author_id, EXCLUDED.author_id)
                ELSE COALESCE(EXCLUDED.author_id, stored.author_id) END,
            committer_id = CASE WHEN :fromStoredEmail THEN COALESCE(stored.committer_id, EXCLUDED.committer_id)
                ELSE COALESCE(EXCLUDED.committer_id, stored.committer_id) END,
            author_email = COALESCE(EXCLUDED.author_email, stored.author_email),
            committer_email = COALESCE(EXCLUDED.committer_email, stored.committer_email),
            git_details_captured_at = COALESCE(EXCLUDED.git_details_captured_at, stored.git_details_captured_at),
            author_erased = stored.author_erased OR (EXCLUDED.author_erased
                AND (NOT :fromStoredEmail OR stored.author_id IS NULL)),
            committer_erased = stored.committer_erased OR (EXCLUDED.committer_erased
                AND (NOT :fromStoredEmail OR stored.committer_id IS NULL))
        """, nativeQuery = true)
    void writeCommit(
            @Param("sha") String sha,
            @Param("message") String message,
            @Param("messageBody") @Nullable String messageBody,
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
            @Param("fromStoredEmail") boolean fromStoredEmail,
            @Param("marks") CommitAdmission.Marks marks);

    /**
     * Stores a commit as a push delivery describes it. A push can arrive after the sync or the Git capture of the same
     * commit, and it carries less, so on a conflict it fills empty values and replaces none. The exception is an actor
     * link: the push names the actor's login, which is better evidence than the stored email match.
     */
    @Transactional
    default void upsertPushedCommit(CommitObservation commit, int changedFiles, Instant now) {
        writePushedCommit(
                commit,
                changedFiles,
                now,
                marks(
                        commit.repositoryId(),
                        commit.author().email(),
                        commit.committer().email(),
                        commit.message(),
                        commit.messageBody()));
    }

    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO git.commit AS stored (author_erased, committer_erased, authored_text_erased, sha, message, message_body, authored_at, committed_at,
            additions, deletions, changed_files, last_sync_at, created_at, updated_at,
            repository_id, author_id, committer_id, author_email, committer_email)
        VALUES (:#{#marks.author()}, :#{#marks.committer()}, :#{#marks.coAuthor()},
            :#{#commit.sha()}, COALESCE(CAST(:#{#commit.message()} AS text), ''),
            CAST(:#{#commit.messageBody()} AS text),
            CAST(:#{#commit.authoredAt()} AS timestamptz), CAST(:#{#commit.committedAt()} AS timestamptz),
            0, 0, :changedFiles, :now, NOW(), NOW(), :#{#commit.repositoryId()},
            CAST(:#{#commit.author().userId()} AS bigint), CAST(:#{#commit.committer().userId()} AS bigint),
            CAST(:#{#commit.author().email()} AS text), CAST(:#{#commit.committer().email()} AS text))
        ON CONFLICT (sha, repository_id) DO UPDATE SET
            authored_text_erased = stored.authored_text_erased OR :#{#marks.coAuthor()},
            message = CASE WHEN stored.message = '' AND stored.git_details_captured_at IS NULL
                THEN EXCLUDED.message ELSE stored.message END,
            message_body = COALESCE(stored.message_body, EXCLUDED.message_body),
            changed_files = CASE WHEN stored.changed_files = 0 AND stored.git_details_captured_at IS NULL
                THEN EXCLUDED.changed_files ELSE stored.changed_files END,
            last_sync_at = EXCLUDED.last_sync_at,
            updated_at = NOW(),
            author_id = COALESCE(EXCLUDED.author_id, stored.author_id),
            committer_id = COALESCE(EXCLUDED.committer_id, stored.committer_id),
            author_email = COALESCE(stored.author_email, EXCLUDED.author_email),
            committer_email = COALESCE(stored.committer_email, EXCLUDED.committer_email),
            author_erased = stored.author_erased OR EXCLUDED.author_erased,
            committer_erased = stored.committer_erased OR EXCLUDED.committer_erased
        """, nativeQuery = true)
    void writePushedCommit(
            @Param("commit") CommitObservation commit,
            @Param("changedFiles") int changedFiles,
            @Param("now") Instant now,
            @Param("marks") CommitAdmission.Marks marks);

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
        UPDATE git.commit SET
            additions = COALESCE(:additions, git.commit.additions),
            deletions = COALESCE(:deletions, git.commit.deletions),
            changed_files = COALESCE(:changedFiles, git.commit.changed_files),
            authored_at = COALESCE(:authoredAt, git.commit.authored_at),
            committed_at = COALESCE(:committedAt, git.commit.committed_at),
            message = COALESCE(:message, git.commit.message),
            message_body = COALESCE(:messageBody, git.commit.message_body),
            parent_count = COALESCE(:parentCount, git.commit.parent_count),
            updated_at = NOW()
        WHERE git.commit.id = :commitId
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
            @Param("parentCount") @Nullable Integer parentCount);

    /** A host can supply a prefix. A later capture supplies every parent in Git order. */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO git.commit_parent (commit_id, ordinal, sha)
        SELECT :commitId, p.position - 1, p.sha
        FROM unnest(CAST(:parents AS text[])) WITH ORDINALITY AS p(sha, position)
        ON CONFLICT (commit_id, ordinal) DO NOTHING
        """, nativeQuery = true)
    void storeParents(@Param("commitId") long commitId, @Param("parents") String[] parents);

    @Modifying
    @Transactional
    @Query(value = """
        WITH captured AS (
            UPDATE git.commit SET parent_count = cardinality(CAST(:parents AS text[])), updated_at = NOW()
            WHERE repository_id = :repositoryId AND sha = :sha
            RETURNING id
        )
        INSERT INTO git.commit_parent (commit_id, ordinal, sha)
        SELECT c.id, p.position - 1, p.sha FROM captured c
        CROSS JOIN unnest(CAST(:parents AS text[])) WITH ORDINALITY AS p(sha, position)
        ON CONFLICT (commit_id, ordinal) DO NOTHING
        """, nativeQuery = true)
    void storeParentsBySha(
            @Param("repositoryId") long repositoryId, @Param("sha") String sha, @Param("parents") String[] parents);
}

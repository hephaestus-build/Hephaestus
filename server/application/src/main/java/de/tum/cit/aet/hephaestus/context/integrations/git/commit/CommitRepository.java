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
    @Query("SELECT c.textErased FROM Commit c WHERE c.repositoryId = :repositoryId AND c.sha = :sha")
    boolean isAuthoredTextErased(@Param("repositoryId") Long repositoryId, @Param("sha") String sha);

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
    @WorkspaceAgnostic("The host supplied parent SHAs for one commit selected by the sync")
    @Query(value = """
        INSERT INTO git.commit_parent (commit_id, ordinal, sha)
        SELECT :commitId, p.position - 1, p.sha
        FROM unnest(CAST(:parents AS text[])) WITH ORDINALITY AS p(sha, position)
        ON CONFLICT (commit_id, ordinal) DO NOTHING
        """, nativeQuery = true)
    void storeParents(@Param("commitId") long commitId, @Param("parents") String[] parents);

    @Modifying
    @Transactional
    @WorkspaceAgnostic("A capture records the parents of one commit in the repository it read")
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

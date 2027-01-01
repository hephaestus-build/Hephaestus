package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CommitRecords;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The repositories in which Git records the work of a person. */
@Transactional(readOnly = true)
public interface GitRecordedWork extends Repository<Item, Long>, CommitRecords {
    /** A missing primary author or an author without a current account prevents attribution. */
    String UNLINKED_COMMIT = """
            (c.text_erased OR NOT EXISTS (
                SELECT FROM git.commit_actor ca WHERE ca.commit_id=c.id AND ca.role='AUTHOR')
            OR EXISTS (
                SELECT FROM git.commit_actor ca
                LEFT JOIN git.actor_account l ON l.actor_id=ca.actor_id AND l.until IS NULL
                WHERE ca.commit_id=c.id AND ca.role<>'COMMITTER' AND l.user_id IS NULL))
            """;

    @Override
    @WorkspaceAgnostic(
            "SCM mirror rows are shared across workspaces; callers pass the ids that one workspace read or recorded")
    @Query(value = """
            SELECT stored.id FROM git.repository stored WHERE stored.id=ANY(:ids)
            """, nativeQuery = true)
    Set<Long> findStoredRepositories(@Param("ids") Long[] ids);

    @Override
    @WorkspaceAgnostic("The repository keys come from the stored selection")
    @Query(value = """
            SELECT DISTINCT c.repository_id FROM git.commit c WHERE c.repository_id=ANY(:ids) AND
            """ + UNLINKED_COMMIT, nativeQuery = true)
    Set<Long> findUnlinkedRepositories(@Param("ids") Long[] ids);

    @Override
    @WorkspaceAgnostic(
            "The erasure of a person finds their repositories in every workspace; each workspace then matches"
                    + " only its own records")
    @Query(value = """
            SELECT DISTINCT ca.repository_id FROM git.commit_actor ca
            JOIN git.actor_account l ON l.actor_id=ca.actor_id AND l.until IS NULL
            WHERE l.user_id=ANY(:users)
            """, nativeQuery = true)
    Set<Long> findCommitRepositories(@Param("users") Long[] users);

    /** All spellings that can appear in a review, including a committer's name that differs from their profile. */
    @Override
    @WorkspaceAgnostic("The person request already selected its accounts")
    @Query(value = """
                SELECT DISTINCT BTRIM(stored.name) FROM provider_user u
                LEFT JOIN git.actor_account l ON l.user_id=u.id AND l.until IS NULL
                LEFT JOIN git.actor c ON c.id=l.actor_id
                CROSS JOIN LATERAL (VALUES (u.login), (u.name), (c.name)) stored(name)
                WHERE u.id=ANY(CAST(:users AS bigint[])) AND BTRIM(stored.name)<>''
                """, nativeQuery = true)
    List<String> names(@Param("users") Long[] users);
}

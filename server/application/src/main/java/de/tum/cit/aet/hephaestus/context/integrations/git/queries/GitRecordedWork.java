package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Set;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The repositories in which Git records the work of a person. */
@Transactional(readOnly = true)
public interface GitRecordedWork extends Repository<Item, Long> {
    /** A missing primary author or an author without a current account prevents attribution. */
    String UNLINKED_COMMIT = """
            (c.text_erased OR NOT EXISTS (
                SELECT FROM git.commit_actor ca WHERE ca.commit_id=c.id AND ca.role='AUTHOR')
            OR EXISTS (
                SELECT FROM git.commit_actor ca
                LEFT JOIN git.actor_account l ON l.actor_id=ca.actor_id AND l.until IS NULL
                WHERE ca.commit_id=c.id AND ca.role<>'COMMITTER' AND l.user_id IS NULL))
            """;

    String CODE_BY_USERS = """
        UNION ALL SELECT i.id, true, i.created_at FROM item i
        WHERE i.workspace_id=:workspaceId AND EXISTS(SELECT FROM\s""" + ScmItemQueryRepository.PLACES + """
             place JOIN git.commit c ON c.repository_id=place.id
             WHERE place.server_id=i.server_id AND place.native_id=i.native_number AND place.kind=i.kind
               AND EXISTS(SELECT FROM git.commit_actor ca
                   JOIN git.actor_account l ON l.actor_id=ca.actor_id AND l.until IS NULL
                   WHERE ca.commit_id=c.id AND l.user_id=ANY(CAST(:users AS bigint[]))))
        """;

    @WorkspaceAgnostic(
            "SCM mirror rows are shared across workspaces; callers pass the ids that one workspace read or recorded")
    @Query(value = """
            SELECT stored.id FROM git.repository stored WHERE stored.id=ANY(:ids)
            """, nativeQuery = true)
    Set<Long> findStoredRepositories(@Param("ids") Long[] ids);

    @WorkspaceAgnostic("The repository keys come from the stored selection")
    @Query(value = """
            SELECT DISTINCT c.repository_id FROM git.commit c WHERE c.repository_id=ANY(:ids) AND
            """ + UNLINKED_COMMIT, nativeQuery = true)
    Set<Long> findUnlinkedRepositories(@Param("ids") Long[] ids);

    @WorkspaceAgnostic(
            "The erasure of a person finds their repositories in every workspace; each workspace then matches"
                    + " only its own records")
    @Query(value = """
            SELECT DISTINCT ca.repository_id FROM git.commit_actor ca
            JOIN git.actor_account l ON l.actor_id=ca.actor_id AND l.until IS NULL
            WHERE l.user_id=ANY(:users)
            """, nativeQuery = true)
    Set<Long> findCommitRepositories(@Param("users") Long[] users);
}

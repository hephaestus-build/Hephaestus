package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Each default method carries the bypass too: it opens only for an annotated method that a caller reaches. */
@WorkspaceAgnostic(RecordedScmWorkRepository.SHARED)
interface RecordedScmWorkRepository extends RecordedScmWork, Repository<Issue, Long> {
    String SHARED = "SCM mirror rows are shared across workspaces; callers pass the ids that one workspace recorded";

    @Override
    @WorkspaceAgnostic(SHARED)
    default Map<Long, Set<Long>> peopleOn(Collection<Long> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        return findRoles(itemIds.toArray(Long[]::new)).stream()
                .collect(Collectors.groupingBy(
                        Role::getItemId, Collectors.mapping(Role::getUserId, Collectors.toUnmodifiableSet())));
    }

    @Override
    @WorkspaceAgnostic(SHARED)
    default Set<Long> withUnlinkedAuthors(Collection<Long> itemIds) {
        return itemIds.isEmpty() ? Set.of() : findUnlinked(itemIds.toArray(Long[]::new));
    }

    @Override
    @WorkspaceAgnostic(SHARED)
    default Set<Long> missingRepositories(Collection<Long> repositoryIds) {
        return repositoryIds.isEmpty() ? Set.of() : findMissing(repositoryIds.toArray(Long[]::new));
    }

    @Override
    @WorkspaceAgnostic(SHARED)
    default Set<Long> repositoriesOf(PersonScope person) {
        return findRepositories(
                person.userIds().toArray(Long[]::new), person.scmArtifactIds().toArray(Long[]::new));
    }

    interface Role {
        Long getItemId();

        Long getUserId();
    }

    @Query(
            value = "SELECT DISTINCT source_id AS \"itemId\", user_id AS \"userId\" FROM ("
                    + ScmPersonSourceIdentityContributor.ROLES
                    + ") roles WHERE source_id = ANY(CAST(:itemIds AS bigint[])) AND user_id IS NOT NULL",
            nativeQuery = true)
    List<Role> findRoles(@Param("itemIds") Long[] itemIds);

    @Query(value = """
            SELECT DISTINCT cp.pull_request_id FROM commit_pull_request cp JOIN git_commit c ON c.id = cp.commit_id
            WHERE cp.pull_request_id = ANY(CAST(:itemIds AS bigint[])) AND (c.author_id IS NULL OR EXISTS (
                SELECT 1 FROM commit_contributor p
                WHERE p.commit_id = c.id AND p.user_id IS NULL AND p.role <> 'COMMITTER'))
            """, nativeQuery = true)
    Set<Long> findUnlinked(@Param("itemIds") Long[] itemIds);

    @Query(value = """
            SELECT asked.id FROM unnest(CAST(:ids AS bigint[])) AS asked(id)
            WHERE NOT EXISTS (SELECT 1 FROM repository stored WHERE stored.id = asked.id)
            """, nativeQuery = true)
    Set<Long> findMissing(@Param("ids") Long[] ids);

    @Query(value = """
            SELECT repository_id FROM git_commit
                WHERE author_id = ANY(CAST(:users AS bigint[])) OR committer_id = ANY(CAST(:users AS bigint[]))
            UNION SELECT c.repository_id FROM commit_contributor p JOIN git_commit c ON c.id = p.commit_id
                WHERE p.user_id = ANY(CAST(:users AS bigint[]))
            UNION SELECT repository_id FROM issue
                WHERE id = ANY(CAST(:items AS bigint[])) AND repository_id IS NOT NULL
            """, nativeQuery = true)
    Set<Long> findRepositories(@Param("users") Long[] users, @Param("items") Long[] items);
}

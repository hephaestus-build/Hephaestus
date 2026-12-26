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

/**
 * Each query carries the bypass, and each default method carries it too: its call of a query does not go through the
 * proxy that opens the bypass.
 */
@WorkspaceAgnostic(RecordedScmWorkRepository.SHARED)
interface RecordedScmWorkRepository extends RecordedScmWork, Repository<Issue, Long> {
    String SHARED =
            "SCM mirror rows are shared across workspaces; callers pass the ids that one workspace read or recorded";

    String PERSON = "The erasure of a person finds their repositories in every workspace; each workspace then matches"
            + " only its own records";

    /**
     * A commit with an author or a co-author whom no link names. The erasure of a co-author deletes their row and leaves
     * only the mark.
     */
    String UNLINKED = """
            (c.author_id IS NULL OR c.authored_text_erased OR EXISTS (
                SELECT 1 FROM commit_contributor p
                WHERE p.commit_id = c.id AND p.user_id IS NULL AND p.role <> 'COMMITTER'))
            """;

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
    default Set<Long> repositoriesWithUnlinkedAuthors(Collection<Long> repositoryIds) {
        return repositoryIds.isEmpty() ? Set.of() : findUnlinkedRepositories(repositoryIds.toArray(Long[]::new));
    }

    String PERSON_ITEMS = "A person's erasure finds the workspaces that indexed their issues and pull requests"
            + " by the ids of these sources, including workspaces the person has left";

    @Override
    @WorkspaceAgnostic(PERSON_ITEMS)
    default Set<Long> workspacesOf(PersonScope person) {
        var ids = person.scmArtifactIds();
        return ids.isEmpty() ? Set.of() : findWorkspaces(ids.toArray(Long[]::new));
    }

    @WorkspaceAgnostic(PERSON_ITEMS)
    @Query(value = """
        SELECT DISTINCT workspace_id FROM item
        WHERE kind IN ('scm.issue', 'scm.pull_request') AND source_id = ANY(CAST(:sourceIds AS bigint[]))
        """, nativeQuery = true)
    Set<Long> findWorkspaces(Long[] sourceIds);

    @Override
    @WorkspaceAgnostic(PERSON)
    default Set<Long> commitRepositoriesOf(PersonScope person) {
        return person.userIds().isEmpty()
                ? Set.of()
                : findRepositories(person.userIds().toArray(Long[]::new), new Long[0]);
    }

    @Override
    @WorkspaceAgnostic(PERSON)
    default Set<Long> repositoriesOf(PersonScope person) {
        return findRepositories(
                person.userIds().toArray(Long[]::new), person.scmArtifactIds().toArray(Long[]::new));
    }

    interface Role {
        Long getItemId();

        Long getUserId();
    }

    @WorkspaceAgnostic(SHARED)
    @Query(
            value = "SELECT DISTINCT source_id AS \"itemId\", user_id AS \"userId\" FROM ("
                    + ScmPersonSourceIdentityContributor.ROLES
                    + ") roles WHERE source_id = ANY(CAST(:itemIds AS bigint[])) AND user_id IS NOT NULL",
            nativeQuery = true)
    List<Role> findRoles(@Param("itemIds") Long[] itemIds);

    @WorkspaceAgnostic(SHARED)
    @Query(value = """
            SELECT asked.id FROM unnest(CAST(:itemIds AS bigint[])) AS asked(id)
            WHERE NOT EXISTS (SELECT 1 FROM issue stored WHERE stored.id = asked.id) OR EXISTS (
                SELECT 1 FROM commit_pull_request cp JOIN git_commit c ON c.id = cp.commit_id
                WHERE cp.pull_request_id = asked.id AND
            """ + UNLINKED + ")", nativeQuery = true)
    Set<Long> findUnlinked(@Param("itemIds") Long[] itemIds);

    @WorkspaceAgnostic(SHARED)
    @Query(value = """
            SELECT asked.id FROM unnest(CAST(:ids AS bigint[])) AS asked(id)
            WHERE NOT EXISTS (SELECT 1 FROM repository stored WHERE stored.id = asked.id) OR EXISTS (
                SELECT 1 FROM git_commit c WHERE c.repository_id = asked.id AND
            """ + UNLINKED + ")", nativeQuery = true)
    Set<Long> findUnlinkedRepositories(@Param("ids") Long[] ids);

    @WorkspaceAgnostic(PERSON)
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

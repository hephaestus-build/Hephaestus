package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople;
import java.util.Set;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The items and the commits of all tools, for {@link RecordedWork}. */
interface RecordedWorkRepository extends Repository<Item, Long> {
    @WorkspaceAgnostic("A person's erasure finds the workspaces that indexed their issues and pull requests"
            + " by the ids of these sources, including workspaces the person has left")
    @Query(value = """
        SELECT DISTINCT workspace_id FROM item
        WHERE kind IN ('scm.issue', 'scm.pull_request') AND source_id = ANY(CAST(:sourceIds AS bigint[]))
        """, nativeQuery = true)
    Set<Long> findWorkspaces(@Param("sourceIds") Long[] sourceIds);

    @WorkspaceAgnostic(
            "SCM mirror rows are shared across workspaces; callers pass the ids that one workspace read or recorded")
    @Query(value = """
            SELECT asked.id FROM unnest(CAST(:ids AS bigint[])) AS asked(id)
            WHERE NOT EXISTS (SELECT 1 FROM git_repository stored WHERE stored.id = asked.id) OR EXISTS (
                SELECT 1 FROM git_commit c WHERE c.repository_id = asked.id AND
            """ + ToolWorkPeople.UNLINKED_COMMIT + ")", nativeQuery = true)
    Set<Long> findUnlinkedRepositories(@Param("ids") Long[] ids);

    @WorkspaceAgnostic(
            "The erasure of a person finds their repositories in every workspace; each workspace then matches"
                    + " only its own records")
    @Query(value = """
            SELECT repository_id FROM git_commit
                WHERE author_id = ANY(CAST(:users AS bigint[])) OR committer_id = ANY(CAST(:users AS bigint[]))
            UNION SELECT c.repository_id FROM commit_contributor p JOIN git_commit c ON c.id = p.commit_id
                WHERE p.user_id = ANY(CAST(:users AS bigint[]))
            """, nativeQuery = true)
    Set<Long> findCommitRepositories(@Param("users") Long[] users);
}

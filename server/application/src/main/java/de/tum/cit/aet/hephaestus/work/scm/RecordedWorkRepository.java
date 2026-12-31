package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;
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

    @Query(value = """
        SELECT min(i.created_at) FROM item i
        WHERE i.workspace_id = :workspaceId AND (
            (i.kind IN ('scm.issue', 'scm.pull_request') AND (i.source_id = ANY(CAST(:changes AS bigint[]))
                OR i.source_id IN (
                    SELECT a.issue_id FROM issue_assignee a WHERE a.user_id = ANY(CAST(:users AS bigint[]))
                    UNION ALL SELECT q.pull_request_id FROM pull_request_requested_reviewers q
                    WHERE q.user_id = ANY(CAST(:users AS bigint[])))))
            OR (i.kind = 'scm.repository' AND i.source_id IN (
                SELECT c.repository_id FROM git_commit c
                WHERE c.author_id = ANY(CAST(:users AS bigint[])) OR c.committer_id = ANY(CAST(:users AS bigint[]))
                UNION ALL SELECT c.repository_id FROM commit_contributor p JOIN git_commit c ON c.id = p.commit_id
                WHERE p.user_id = ANY(CAST(:users AS bigint[])))))
        """, nativeQuery = true)
    @Nullable
    Instant findFirstStored(
            @Param("workspaceId") long workspaceId, @Param("changes") Long[] changes, @Param("users") Long[] users);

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

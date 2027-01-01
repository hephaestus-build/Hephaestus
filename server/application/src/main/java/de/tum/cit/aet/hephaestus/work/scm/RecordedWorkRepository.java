package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The items and the commits of all tools, for {@link RecordedWork}. */
@Transactional(readOnly = true)
interface RecordedWorkRepository extends Repository<Item, Long> {
    @Query(value = """
        SELECT min(i.created_at) FROM item i
        WHERE i.workspace_id=:workspaceId AND (EXISTS(SELECT FROM\s""" + ScmItemQueryRepository.WORK + """
             w WHERE w.provider_id=i.server_id AND CAST(w.native_id AS text)=i.native_id AND w.kind=i.kind
                 AND w.id=ANY(CAST(:changes AS bigint[])))
            OR EXISTS(SELECT FROM\s""" + ScmItemQueryRepository.PLACES + """
             place JOIN git_commit c ON c.repository_id=place.id
             WHERE place.provider_id=i.server_id AND CAST(place.native_id AS text)=i.native_id AND place.kind=i.kind
               AND (c.author_id=ANY(CAST(:users AS bigint[])) OR c.committer_id=ANY(CAST(:users AS bigint[]))
                  OR EXISTS(SELECT FROM commit_contributor p WHERE p.commit_id=c.id AND p.user_id=ANY(CAST(:users AS bigint[]))))))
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

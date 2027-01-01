package de.tum.cit.aet.hephaestus.context.entities.items.scm;

import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The items and the commits of all tools, for {@link RecordedWork}. */
@Transactional(readOnly = true)
interface RecordedWorkRepository extends Repository<Item, Long> {
    interface ShowingRow {
        long getItemId();

        boolean getCode();

        Instant getSince();
    }

    /** A review belongs to the pull request that it was submitted on, so the people of that one decide for it too. */
    @NativeQuery("""
        SELECT i.id AS itemId, false AS code, i.created_at AS since FROM item i
        WHERE i.workspace_id=:workspaceId AND (EXISTS(SELECT FROM\s""" + ScmItemQueryRepository.WORK + """
             w WHERE w.server_id=i.server_id AND w.native_id=i.native_number AND w.kind=i.kind
                 AND w.kind<>'github.pull_request_review' AND w.id=ANY(CAST(:changes AS bigint[])))
            OR i.kind='github.pull_request_review' AND EXISTS(SELECT FROM public.scm_item_row v
             WHERE v.kind=i.kind AND v.server_id=i.server_id AND v.native_id=i.native_number
                 AND v.parent_row_id=ANY(CAST(:changes AS bigint[]))))
        UNION ALL SELECT i.id, true, i.created_at FROM item i
        WHERE i.workspace_id=:workspaceId AND EXISTS(SELECT FROM\s""" + ScmItemQueryRepository.PLACES + """
             place JOIN git_commit c ON c.repository_id=place.id
             WHERE place.server_id=i.server_id AND place.native_id=i.native_number AND place.kind=i.kind
               AND (c.author_id=ANY(CAST(:users AS bigint[])) OR c.committer_id=ANY(CAST(:users AS bigint[]))
                  OR EXISTS(SELECT FROM commit_contributor p WHERE p.commit_id=c.id AND p.user_id=ANY(CAST(:users AS bigint[])))))
        """)
    List<ShowingRow> findShowing(
            @Param("workspaceId") long workspaceId, @Param("changes") Long[] changes, @Param("users") Long[] users);

    @NativeQuery("""
        SELECT root.id FROM item i JOIN\s""" + ScmItemQueryRepository.WORK + """
             w ON w.server_id=i.server_id AND w.native_id=i.native_number AND w.kind=i.kind
        JOIN\s""" + ScmItemQueryRepository.PLACES + """
             place ON place.id=w.repository_id
        JOIN item root ON root.workspace_id=i.workspace_id AND root.server_id=place.server_id AND root.kind=place.kind
            AND root.native_number=place.native_id
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId
        """)
    Optional<Long> findRepositoryItem(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    @WorkspaceAgnostic(
            "SCM mirror rows are shared across workspaces; callers pass the ids that one workspace read or recorded")
    @Query(value = """
            SELECT stored.id FROM git_repository stored WHERE stored.id=ANY(:ids)
            """, nativeQuery = true)
    Set<Long> findStoredRepositories(@Param("ids") Long[] ids);

    @WorkspaceAgnostic("The repository keys come from the stored selection")
    @Query(value = """
            SELECT DISTINCT c.repository_id FROM git_commit c WHERE c.repository_id=ANY(:ids) AND
            """ + ToolWorkPeople.UNLINKED_COMMIT, nativeQuery = true)
    Set<Long> findUnlinkedRepositories(@Param("ids") Long[] ids);

    @WorkspaceAgnostic(
            "The erasure of a person finds their repositories in every workspace; each workspace then matches"
                    + " only its own records")
    @Query(value = """
            SELECT DISTINCT linked.repository_id FROM provider_user u JOIN (
                SELECT repository_id,author_id AS user_id FROM git_commit
                UNION ALL SELECT repository_id,committer_id FROM git_commit
                UNION ALL SELECT c.repository_id,p.user_id FROM commit_contributor p JOIN git_commit c ON c.id=p.commit_id
            ) linked ON linked.user_id=u.id WHERE u.id=ANY(:users)
            """, nativeQuery = true)
    Set<Long> findCommitRepositories(@Param("users") Long[] users);
}

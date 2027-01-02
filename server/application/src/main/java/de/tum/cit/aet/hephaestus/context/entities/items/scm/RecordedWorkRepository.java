package de.tum.cit.aet.hephaestus.context.entities.items.scm;

import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.NativeQuery;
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
             place WHERE place.server_id=i.server_id AND place.native_id=i.native_number AND place.kind=i.kind
               AND place.id=ANY(CAST(:repositories AS bigint[])))
        """)
    List<ShowingRow> findShowing(
            @Param("workspaceId") long workspaceId,
            @Param("changes") Long[] changes,
            @Param("repositories") Long[] repositories);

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
}

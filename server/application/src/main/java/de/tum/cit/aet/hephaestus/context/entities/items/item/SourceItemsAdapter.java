package de.tum.cit.aet.hephaestus.context.entities.items.item;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class SourceItemsAdapter implements SourceItems {
    private final JdbcClient jdbc;
    private final DocumentImports imports;
    private final ThreadImports chat;
    private final ActorPlaces places;

    @Override
    public List<Match> find(List<Long> issuesAndPullRequests, List<Long> threads, List<Long> documents) {
        if (issuesAndPullRequests.isEmpty() && threads.isEmpty() && documents.isEmpty()) return List.of();
        var pairs = chat.items(threads);
        var found = new ArrayList<Match>();
        places.inOwnWorkspaces(workspace -> {
            var discussed = pairs.stream()
                    .filter(pair -> pair.workspaceId() == workspace)
                    .map(Match::itemId)
                    .toList();
            found.addAll(inWorkspace(workspace, issuesAndPullRequests, discussed, imports.itemIds(documents)));
        });
        return List.copyOf(found);
    }

    private List<Match> inWorkspace(
            long workspace, List<Long> issuesAndPullRequests, List<Long> discussed, List<Long> documentItems) {
        return jdbc.sql("""
                WITH sources AS (
                    SELECT i.id FROM item i JOIN\s""" + ScmItemQueryRepository.WORK + """
                     w ON w.kind=i.kind AND w.server_id=i.server_id AND w.native_id=i.native_number
                    WHERE i.workspace_id=:workspace AND w.id=ANY(:issues)
                        AND i.kind IN ('github.issue','github.pull_request','gitlab.work_item','gitlab.merge_request')
                    UNION ALL SELECT unnest(:discussed)
                    UNION ALL SELECT id FROM item
                        WHERE workspace_id=:workspace AND kind='outline.document' AND id=ANY(:documentItems)
                )
                SELECT id, bool_or(direct) FROM (
                    SELECT id, true AS direct FROM sources
                    UNION ALL
                    SELECT child.item_id,false FROM sources s JOIN item_connection child
                        ON child.workspace_id=:workspace AND child.parent_item_id=s.id
                ) matches GROUP BY id
                """)
                .param("workspace", workspace)
                .param("issues", new SqlArrayValue("bigint", issuesAndPullRequests.toArray()))
                .param("discussed", new SqlArrayValue("bigint", discussed.toArray()))
                .param("documentItems", new SqlArrayValue("bigint", documentItems.toArray()))
                .query((row, index) -> new Match(workspace, row.getLong(1), row.getBoolean(2)))
                .list();
    }
}

package de.tum.cit.aet.hephaestus.context.entities.items.item;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SourceItemsAdapter implements SourceItems {
    private final JdbcClient jdbc;
    private final DocumentImports imports;
    private final ThreadImports chat;

    @Override
    @WorkspaceAgnostic("A person's source ids bound the search for copies in every workspace that holds their work")
    public List<Match> find(List<Long> issuesAndPullRequests, List<Long> threads, List<Long> documents) {
        if (issuesAndPullRequests.isEmpty() && threads.isEmpty() && documents.isEmpty()) return List.of();
        var pairs = chat.items(threads);
        return jdbc.sql("""
                WITH sources AS (
                    SELECT i.workspace_id,i.id FROM item i JOIN\s""" + ScmItemQueryRepository.WORK + """
                     w ON w.kind=i.kind AND w.server_id=i.server_id AND w.native_id=i.native_number
                    WHERE w.id=ANY(:issues) AND i.kind IN ('github.issue','github.pull_request','gitlab.work_item','gitlab.merge_request')
                    UNION ALL SELECT * FROM unnest(:threadWorkspaces, :threadItems)
                    UNION ALL SELECT workspace_id,id FROM item WHERE kind='outline.document' AND id=ANY(:documentItems)
                )
                SELECT workspace_id, id, bool_or(direct) FROM (
                    SELECT workspace_id, id, true AS direct FROM sources
                    UNION ALL
                    SELECT child.workspace_id,child.item_id,false FROM sources s JOIN item_connection child
                        ON (child.workspace_id,child.parent_item_id)=(s.workspace_id,s.id)
                ) matches GROUP BY workspace_id, id
                """)
                .param("issues", new SqlArrayValue("bigint", issuesAndPullRequests.toArray()))
                .param(
                        "threadWorkspaces",
                        new SqlArrayValue(
                                "bigint", pairs.stream().map(Match::workspaceId).toArray()))
                .param(
                        "threadItems",
                        new SqlArrayValue(
                                "bigint", pairs.stream().map(Match::itemId).toArray()))
                .param(
                        "documentItems",
                        new SqlArrayValue("bigint", imports.itemIds(documents).toArray()))
                .query((row, index) -> new Match(row.getLong(1), row.getLong(2), row.getBoolean(3)))
                .list();
    }
}

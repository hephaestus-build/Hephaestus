package de.tum.cit.aet.hephaestus.work.item;

import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SourceItemsAdapter implements SourceItems {
    private final NamedParameterJdbcTemplate jdbc;
    private final DocumentImports imports;

    @Override
    @WorkspaceAgnostic("A person's source ids bound the search for copies in every workspace that holds their work")
    public List<Match> find(List<Long> issuesAndPullRequests, List<Long> threads, List<Long> documents) {
        if (issuesAndPullRequests.isEmpty() && threads.isEmpty() && documents.isEmpty()) return List.of();
        return jdbc.query(
                """
                WITH sources AS (
                    SELECT i.workspace_id,i.id FROM item i JOIN\s"""
                + ScmItemQueryRepository.WORK + """
                     w ON w.kind=i.kind AND w.provider_id=i.server_id AND CAST(w.native_id AS text)=i.native_id
                    WHERE w.id=ANY(:issues) AND i.kind IN ('github.issue','github.pull_request','gitlab.work_item','gitlab.merge_request')
                    UNION ALL SELECT workspace_id,item_id FROM slack.thread WHERE id=ANY(:threads)
                    UNION ALL SELECT workspace_id,id FROM item WHERE kind='docs.document' AND id=ANY(:documentItems)
                )
                SELECT workspace_id, id, bool_or(direct) FROM (
                    SELECT workspace_id, id, true AS direct FROM sources
                    UNION ALL
                    SELECT child.workspace_id,child.item_id,false FROM sources s JOIN item_connection child
                        ON (child.workspace_id,child.parent_item_id)=(s.workspace_id,s.id)
                ) matches GROUP BY workspace_id, id
                """,
                Map.of(
                        "issues", new SqlArrayValue("bigint", issuesAndPullRequests.toArray()),
                        "threads", new SqlArrayValue("bigint", threads.toArray()),
                        "documentItems",
                                new SqlArrayValue(
                                        "bigint", imports.itemIds(documents).toArray())),
                (row, index) -> new Match(row.getLong(1), row.getLong(2), row.getBoolean(3)));
    }
}

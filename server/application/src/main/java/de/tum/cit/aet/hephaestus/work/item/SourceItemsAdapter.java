package de.tum.cit.aet.hephaestus.work.item;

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
                    SELECT workspace_id, id, connection_id, source_tool FROM item
                    WHERE (kind IN ('scm.issue','scm.pull_request') AND source_id=ANY(:issues))
                       OR (kind='chat.thread' AND source_id=ANY(:threads))
                       OR (kind='docs.document' AND id=ANY(:documentItems))
                )
                SELECT workspace_id, id, bool_or(direct) FROM (
                    SELECT workspace_id, id, true AS direct FROM sources
                    UNION ALL
                    SELECT child.workspace_id, child.id, false FROM sources s JOIN item child
                        ON (child.workspace_id,child.parent_id)=(s.workspace_id,s.id)
                        AND (
                            (child.connection_id IS NOT DISTINCT FROM s.connection_id
                             AND child.source_tool IS NOT DISTINCT FROM s.source_tool)
                            -- A removed child can lose its mirror before migration and still hold personal copies.
                            OR (child.removed_at IS NOT NULL AND child.connection_id IS NULL AND child.source_tool IS NULL)
                        )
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

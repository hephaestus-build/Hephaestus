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

    @Override
    @WorkspaceAgnostic("A person's source ids bound the search for copies in every workspace that holds their work")
    public List<Match> find(List<Long> issuesAndPullRequests, List<Long> threads, List<Long> documents) {
        if (issuesAndPullRequests.isEmpty() && threads.isEmpty() && documents.isEmpty()) return List.of();
        return jdbc.query(
                """
                WITH sources AS (
                    SELECT workspace_id, id FROM item
                    WHERE (kind IN ('scm.issue','scm.pull_request') AND source_id=ANY(:issues))
                       OR (kind='chat.thread' AND source_id=ANY(:threads))
                       OR (kind='docs.document' AND source_id=ANY(:documents))
                )
                SELECT workspace_id, id, bool_or(direct) FROM (
                    SELECT workspace_id, id, true AS direct FROM sources
                    UNION ALL
                    SELECT child.workspace_id, child.id, false FROM sources s JOIN item child
                        ON (child.workspace_id,child.parent_id)=(s.workspace_id,s.id)
                ) matches GROUP BY workspace_id, id
                """,
                Map.of(
                        "issues", new SqlArrayValue("bigint", issuesAndPullRequests.toArray()),
                        "threads", new SqlArrayValue("bigint", threads.toArray()),
                        "documents", new SqlArrayValue("bigint", documents.toArray())),
                (row, index) -> new Match(row.getLong(1), row.getLong(2), row.getBoolean(3)));
    }
}

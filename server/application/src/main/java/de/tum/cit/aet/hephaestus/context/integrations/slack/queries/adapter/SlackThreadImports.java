package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SlackThreadImports implements SourceItems.ThreadImports {
    private final JdbcClient jdbc;

    @Override
    @WorkspaceAgnostic("Personal export and erasure follow a person's thread ids across workspaces")
    public List<SourceItems.Match> items(Collection<Long> threadIds) {
        if (threadIds.isEmpty()) return List.of();
        return jdbc.sql("SELECT workspace_id, item_id FROM slack.thread WHERE id=ANY(:threads)")
                .param("threads", new SqlArrayValue("bigint", threadIds.toArray()))
                .query((row, index) -> new SourceItems.Match(row.getLong(1), row.getLong(2), true))
                .list();
    }
}

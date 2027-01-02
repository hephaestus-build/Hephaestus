package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class SlackThreadImports implements SourceItems.ThreadImports {
    private final JdbcClient jdbc;
    private final ActorPlaces places;

    @Override
    public List<SourceItems.Match> items(Collection<Long> threadIds) {
        if (threadIds.isEmpty()) return List.of();
        var found = new ArrayList<SourceItems.Match>();
        places.inOwnWorkspaces(workspace -> found.addAll(
                jdbc.sql("SELECT item_id FROM slack.thread WHERE workspace_id=:workspace AND id=ANY(:threads)")
                        .param("workspace", workspace)
                        .param("threads", new SqlArrayValue("bigint", threadIds.toArray()))
                        .query((row, index) -> new SourceItems.Match(workspace, row.getLong(1), true))
                        .list()));
        return List.copyOf(found);
    }
}

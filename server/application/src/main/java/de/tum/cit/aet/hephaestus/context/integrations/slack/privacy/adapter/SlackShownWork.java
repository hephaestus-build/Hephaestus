package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.evidence.ShownWork;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** The threads with a message of the person. No look was before the first of these messages. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackShownWork implements ShownWork.Source {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public Map<Long, Instant> of(long workspaceId, PersonScope person) {
        var bindings = new HashMap<>(JdbcPersonDataStore.parameters(person, mapper));
        bindings.put("workspace", workspaceId);
        var threads = new HashMap<Long, Instant>();
        jdbc.query("""
                SELECT d.item_id,min(to_timestamp(t.slack_ts::double precision)) FROM slack.message t
                JOIN slack.thread d ON d.workspace_id=t.workspace_id AND d.connection_id=t.connection_id
                    AND d.slack_team_id=t.slack_team_id AND d.slack_channel_id=t.slack_channel_id
                    AND d.slack_thread_ts=coalesce(t.slack_thread_ts,t.slack_ts)
                WHERE t.workspace_id=:workspace AND (%s) GROUP BY d.item_id
                """.formatted(IntegrationSlackPersonDataCatalog.WRITTEN), bindings, (RowCallbackHandler)
                row -> threads.put(row.getLong(1), row.getTimestamp(2).toInstant()));
        return threads;
    }
}

package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Remove only the subject's participation from a shared conversation. What Hephaestus wrote there can repeat their words,
 * so the stored copy of it goes too.
 */
@ErasesColumns("slack.thread.participant_account_ids")
final class SlackThreadPersonDataContributor implements PersonDataCatalog.Store {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    SlackThreadPersonDataContributor(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Override
    public String store() {
        return "slack_thread";
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        // The key is the thread alone. The participation to remove is the scope's account, so a thread that an earlier
        // pass already left selects with the same key when a resumed erasure selects again (#5258).
        return new PersonDataSelection(jdbc.query(
                "SELECT t.id,t.workspace_id FROM slack.thread t WHERE t.id = ANY(:conversations) OR EXISTS(SELECT 1"
                        + " FROM unnest(t.participant_account_ids) account_id WHERE account_id = :account) ORDER BY t.id",
                JdbcPersonDataStore.parameters(person, mapper),
                (rs, row) -> key(rs)));
    }

    private static PersonDataSelection.RowKey key(ResultSet row) throws SQLException {
        return new PersonDataSelection.RowKey(
                Map.of("id", Long.toString(row.getLong(1)), "workspace_id", Long.toString(row.getLong(2))));
    }

    /** The thread stays for its other participants. The person's part is only their place among the participants. */
    @Override
    public PersonDataSelection left(PersonScope person) {
        return new PersonDataSelection(jdbc.query(
                "SELECT t.id,t.workspace_id FROM slack.thread t WHERE :account = ANY(t.participant_account_ids) ORDER"
                        + " BY t.id",
                Map.of("account", account(person)),
                (rs, row) -> key(rs)));
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        List<JsonNode> rows = new ArrayList<>();
        for (var key : selection.rows())
            rows.addAll(jdbc.query(
                    "SELECT"
                            + " jsonb_build_object('id',id,'workspaceId',workspace_id,'slackTeamId',slack_team_id,'slackChannelId',slack_channel_id,'slackThreadTs',slack_thread_ts,'participantAccountIds',to_jsonb(ARRAY(SELECT"
                            + " account_id FROM unnest(participant_account_ids) account_id WHERE account_id ="
                            + " :account)))::text FROM slack.thread WHERE id=:id",
                    Map.of("id", Long.valueOf(key.columns().get("id")), "account", account(frozenScope)),
                    (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1)))));
        return List.copyOf(rows);
    }
    /** A late message changes the counts and timestamps even for a person without an account. */
    @Override
    public boolean reapplyOnRetry() {
        return true;
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        var added = Set.copyOf(selection.unerased());
        long rows = 0;
        for (var key : selection.rows()) {
            int affected = jdbc.update(
                    "UPDATE slack.thread t SET message_count=(SELECT count(*) FROM slack.message m WHERE"
                            + " m.workspace_id=t.workspace_id AND m.connection_id IS NOT DISTINCT FROM t.connection_id AND"
                            + " m.slack_team_id=t.slack_team_id AND m.slack_channel_id=t.slack_channel_id AND"
                            + " COALESCE(m.slack_thread_ts,m.slack_ts)=t.slack_thread_ts AND m.deleted_at IS"
                            + " NULL),first_ts=(SELECT min(m.slack_ts) FROM slack.message m WHERE"
                            + " m.workspace_id=t.workspace_id AND m.connection_id IS NOT DISTINCT FROM t.connection_id AND"
                            + " m.slack_team_id=t.slack_team_id AND m.slack_channel_id=t.slack_channel_id AND"
                            + " COALESCE(m.slack_thread_ts,m.slack_ts)=t.slack_thread_ts AND m.deleted_at IS"
                            + " NULL),last_ts=(SELECT max(m.slack_ts) FROM slack.message m WHERE"
                            + " m.workspace_id=t.workspace_id AND m.connection_id IS NOT DISTINCT FROM t.connection_id AND"
                            + " m.slack_team_id=t.slack_team_id AND m.slack_channel_id=t.slack_channel_id AND"
                            + " COALESCE(m.slack_thread_ts,m.slack_ts)=t.slack_thread_ts AND m.deleted_at IS"
                            + " NULL),last_reviewed_ts=NULL,own_messages='[]',participant_account_ids=array_remove(participant_account_ids,"
                            + " :account) WHERE id=:id",
                    Map.of("id", Long.valueOf(key.columns().get("id")), "account", account(frozenScope)));
            if (added.isEmpty() || added.contains(key)) rows += affected;
        }
        return rows;
    }

    /** An erasure without an account removes no participation: participation is recorded by account. */
    private static long account(PersonScope scope) {
        return Objects.requireNonNullElse(scope.accountId(), -1L);
    }
}

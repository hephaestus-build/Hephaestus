package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
class SlackThreadMessagesImpl implements SlackThreadMessages {
    private final JdbcClient jdbc;
    private final ItemImports imports;
    private final ApplicationEventPublisher events;

    @Override
    @Transactional
    public void refreshMentions(long workspaceId, String teamId, String channelId, String stamp) {
        publishMentions(workspaceId, teamId, channelId, stamp);
    }

    private void publishMentions(long workspaceId, String teamId, String channelId, String stamp) {
        jdbc.sql("""
            SELECT t.connection_id,t.item_id, c.server_id,t.slack_thread_ts,t.last_ts
            FROM slack.thread t JOIN slack.message m ON t.workspace_id=m.workspace_id AND t.connection_id=m.connection_id
               AND t.slack_team_id=m.slack_team_id AND t.slack_channel_id=m.slack_channel_id
               AND t.slack_thread_ts=coalesce(m.slack_thread_ts,m.slack_ts)
            JOIN active_connection c ON c.workspace_id=t.workspace_id AND c.connection_id=t.connection_id
            WHERE t.workspace_id=? AND t.slack_team_id=? AND t.slack_channel_id=? AND m.slack_ts=? FOR UPDATE OF t
            """)
                .params(workspaceId, teamId, channelId, stamp)
                .query((row, index) -> new SlackThreadMessages.Changed(
                        workspaceId,
                        row.getLong(1),
                        new SlackAccess.Selection(
                                row.getLong(2),
                                row.getLong(3),
                                teamId,
                                channelId,
                                row.getString(4),
                                row.getString(5),
                                false,
                                false)))
                .optional()
                .ifPresent(events::publishEvent);
    }

    @Override
    @Transactional
    public void upsertOnMessage(
            long workspaceId,
            String teamId,
            String slackChannelId,
            String slackThreadTs,
            String slackTs,
            @Nullable Long authorAccountId) {
        var item = jdbc.sql("""
                SELECT c.connection_id,c.lifecycle_generation,c.credentials_generation
                FROM slack.channel ch JOIN active_connection c
                    ON (c.workspace_id,c.connection_id,c.provider_team_id)=(ch.workspace_id,ch.connection_id,ch.slack_team_id)
                WHERE ch.workspace_id=? AND ch.slack_team_id=? AND ch.slack_channel_id=?
                  AND c.kind='SLACK' AND c.server_id=ch.server_id
                """)
                .params(workspaceId, teamId, slackChannelId)
                .query((row, index) -> imports.supply(
                        new WorkspaceConnectionRef(IntegrationKind.SLACK, workspaceId, teamId, row.getLong(1)),
                        new ConnectionVersion(row.getLong(2), row.getLong(3)),
                        ThreadEvents.THREAD,
                        SlackThreadRemoval.place(teamId, slackChannelId, slackThreadTs),
                        null))
                .single();

        // Slack timestamps have fixed-width seconds and microseconds, so string order is chronological.
        jdbc.sql("""
        INSERT INTO slack.thread (workspace_id, connection_id, item_id, slack_team_id, slack_channel_id, slack_thread_ts, first_ts, last_ts, message_count, participant_account_ids, has_unstored_reply, created_at)
        VALUES (
            :workspaceId, :connectionId, :itemId,
            :teamId, :slackChannelId, :slackThreadTs, :slackTs, :slackTs, 1,
            CASE WHEN CAST(:authorAccountId AS bigint) IS NULL THEN '{}'::bigint[] ELSE ARRAY[CAST(:authorAccountId AS bigint)] END,
            CASE WHEN :slackThreadTs=:slackTs THEN false END,
            now()
        )
        ON CONFLICT (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_thread_ts) DO UPDATE SET
            first_ts = CASE
                WHEN thread.first_ts IS NULL OR EXCLUDED.first_ts < thread.first_ts
                THEN EXCLUDED.first_ts ELSE thread.first_ts END,
            last_ts = CASE
                WHEN thread.last_ts IS NULL OR EXCLUDED.last_ts > thread.last_ts
                THEN EXCLUDED.last_ts ELSE thread.last_ts END,
            message_count = thread.message_count + 1,
            participant_account_ids = CASE
                WHEN CAST(:authorAccountId AS bigint) IS NULL OR CAST(:authorAccountId AS bigint) = ANY(thread.participant_account_ids)
                THEN thread.participant_account_ids
                ELSE array_append(thread.participant_account_ids, CAST(:authorAccountId AS bigint)) END
        """)
                .param("workspaceId", workspaceId)
                .param("connectionId", item.connectionId())
                .param("itemId", item.itemId())
                .param("teamId", teamId)
                .param("slackChannelId", slackChannelId)
                .param("slackThreadTs", slackThreadTs)
                .param("slackTs", slackTs)
                .param("authorAccountId", authorAccountId)
                .update();
        publishMentions(workspaceId, teamId, slackChannelId, slackTs);
    }
}

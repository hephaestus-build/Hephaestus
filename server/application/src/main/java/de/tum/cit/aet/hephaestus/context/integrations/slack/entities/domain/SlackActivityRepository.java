package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface SlackActivityRepository extends Repository<SlackMessage, Long> {
    int BATCH = 100;

    @NativeQuery("""
        SELECT DISTINCT connection_id FROM slack.channel
        WHERE workspace_id=:workspaceId AND connection_id IS NOT NULL AND consent_state='ACTIVE'
        """)
    List<Long> connections(long workspaceId);

    /** {@code channels} are the channels that Slack opened for the account now. */
    record Window(
            long account,
            List<String> channels,
            String start,
            String end,
            boolean own,
            boolean daily,
            List<Long> accounts) {
        public String[] opened() {
            return channels.toArray(String[]::new);
        }

        public boolean grouped() {
            return !accounts.isEmpty();
        }

        public Long[] selected() {
            return accounts.toArray(Long[]::new);
        }
    }

    record Cursor(String stamp, long item) {}

    interface Candidate {
        long getItemId();

        long getThreadId();

        String getLatest();
    }

    interface Turn {
        long getItemId();

        long getThreadId();

        String getStamp();

        String getRoot();

        @Nullable
        String getActor();

        @Nullable
        String getAuthor();

        @Nullable
        String getActorName();

        @Nullable
        String getAuthorName();

        int getTotal();

        int getOpenings();

        int getDayCount();
    }

    // Only the original send time is an occurrence. Edits and reconciliation cannot move a message into a range.
    String TURNS = """
        FROM slack.thread t JOIN item i ON i.workspace_id=t.workspace_id
          AND i.id=t.item_id AND i.kind='slack.thread' AND i.source_tool='SLACK' AND i.removed_at IS NULL
        JOIN slack.message m ON m.workspace_id=t.workspace_id AND m.connection_id=t.connection_id
          AND m.slack_team_id=t.slack_team_id AND m.slack_channel_id=t.slack_channel_id
          AND coalesce(m.slack_thread_ts,m.slack_ts)=t.slack_thread_ts
        JOIN slack.channel c ON c.workspace_id=m.workspace_id AND c.connection_id=m.connection_id
          AND c.slack_team_id=m.slack_team_id AND c.slack_channel_id=m.slack_channel_id
        WHERE t.workspace_id=:workspaceId AND t.connection_id=:connectionId
          AND t.slack_channel_id = ANY(CAST(:#{#window.opened()} AS varchar[]))
          AND (c.readers_notice_at IS NOT NULL OR :#{#window.account()} = ANY(t.participant_account_ids))
          AND c.consent_announcement_id IS NOT NULL AND c.ingest_after IS NOT NULL
          AND m.slack_ts ~ '^[0-9]{10}[.][0-9]{6}$' AND t.slack_thread_ts ~ '^[0-9]{10}[.][0-9]{6}$'
          AND m.slack_ts >= t.slack_thread_ts AND m.slack_ts < :#{#window.end()}
          AND btrim(m.text)<>''
        """ + SlackMessageRepository.MESSAGE_READ_GUARD;

    /** The name of the author of message {@code m}, only for a member whom the workspace shows now. */
    String AUTHOR_NAME = """
        (SELECT a.display_name FROM person_view person JOIN integration_server_view provider ON person.server_id=provider.id
           JOIN account_view a ON a.account_id=person.account_id
           JOIN member_view member ON member.workspace_id=m.workspace_id AND member.account_id=a.account_id
         WHERE provider.type='SLACK' AND provider.server_url='https://slack.com' AND person.link_stands
            AND provider.id=(SELECT server_id FROM active_connection WHERE workspace_id=:workspaceId
                AND connection_id=:connectionId AND kind='SLACK' AND provider_team_id=m.slack_team_id)
           AND person.provider_team_id=m.slack_team_id AND person.provider_user_key=m.author_slack_user_id
           AND person.account_id=m.author_account_id AND member.is_current AND NOT member.hidden
           AND a.status='ACTIVE')
        """;

    String SELECTED = """
        m.slack_ts >= :#{#window.start()}
        AND (NOT :#{#window.own()} OR m.author_account_id=:#{#window.account()})
        AND (NOT :#{#window.grouped()} OR m.author_account_id=ANY(CAST(:#{#window.selected()} AS bigint[])))
        AND ((NOT :#{#window.own()} AND NOT :#{#window.grouped()}) OR EXISTS (
          SELECT 1 FROM person_view person JOIN integration_server_view provider ON person.server_id=provider.id
          WHERE provider.type='SLACK' AND provider.server_url='https://slack.com' AND person.link_stands
            AND provider.id=(SELECT server_id FROM active_connection WHERE workspace_id=:workspaceId
                AND connection_id=:connectionId AND kind='SLACK' AND provider_team_id=m.slack_team_id)
            AND person.provider_team_id=m.slack_team_id AND person.provider_user_key=m.author_slack_user_id
            AND person.account_id=m.author_account_id))
        """;

    @NativeQuery("""
        SELECT i.id AS itemId, t.id AS threadId, max(m.slack_ts) AS latest
        """ + TURNS + " AND " + SELECTED + """
        GROUP BY i.id,t.id
        HAVING (max(m.slack_ts), i.id) < (:#{#cursor.stamp()}, :#{#cursor.item()})
        ORDER BY latest DESC, i.id DESC LIMIT
        """ + BATCH)
    List<Candidate> page(long workspaceId, long connectionId, String activeTeamId, Window window, Cursor cursor);

    // Keep the root's author even if only replies fall in the range. Never use a reply as a substitute.
    @NativeQuery("""
        WITH readable AS (
          SELECT i.id AS itemId,t.id AS threadId,m.slack_ts AS stamp,t.slack_thread_ts AS root,
            m.author_slack_user_id AS actor,
        """ + AUTHOR_NAME + """
             AS actorName,
            max(m.author_slack_user_id) FILTER (WHERE m.slack_ts=t.slack_thread_ts) OVER (PARTITION BY i.id) AS author,
        """ + SELECTED + " AS selected " + TURNS + """
          AND i.id IN (:itemIds)
        ), named AS (
          SELECT *, max(actorName) FILTER (WHERE stamp=root) OVER (PARTITION BY itemId) AS authorName
          FROM readable
        ), ranked AS (
          SELECT *, row_number() OVER (PARTITION BY itemId ORDER BY stamp DESC) AS position,
            count(*) OVER (PARTITION BY itemId) AS total,
            count(*) OVER day_kind AS dayCount,
            row_number() OVER (day_kind ORDER BY stamp DESC) AS inDay,
            count(*) FILTER (WHERE stamp=root) OVER (PARTITION BY itemId) AS openings
          FROM named WHERE selected
          WINDOW day_kind AS (PARTITION BY itemId, (stamp=root), CAST(left(stamp,10) AS bigint) / 86400)
        )
        SELECT itemId,threadId,stamp,root,actor,author,actorName,authorName,total,openings,dayCount FROM ranked
        WHERE CASE WHEN :#{#window.daily()} THEN inDay=1 ELSE position>:offset AND position<=CAST(:offset AS bigint)+:maximum END ORDER BY itemId,stamp DESC
        """)
    List<Turn> turns(
            long workspaceId,
            long connectionId,
            String activeTeamId,
            Window window,
            Collection<Long> itemIds,
            int offset,
            int maximum);
}

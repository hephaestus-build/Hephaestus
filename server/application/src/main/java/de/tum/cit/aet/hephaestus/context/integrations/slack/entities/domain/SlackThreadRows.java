package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository.Cursor;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository.Window;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Threads and their messages for a reader whom {@code ChannelReaders} admitted. Check its proof in the same transaction. */
@Transactional(readOnly = true)
public interface SlackThreadRows extends Repository<SlackThread, Long> {
    int BATCH = 100;

    /**
     * What one message of a thread must be. All parts hold for the same message.
     *
     * @param from the first Slack time
     * @param until the Slack time after the last one
     * @param people accounts that the author of the message must have linked now; empty for everybody
     * @param words part of the text in any case; empty for any text
     * @param answered {@code true} or {@code false} for threads of which this is known; empty for every thread
     */
    record Match(String from, String until, List<Long> people, String words, String answered) {
        public Long[] accounts() {
            return people.toArray(Long[]::new);
        }

        public boolean anybody() {
            return people.isEmpty();
        }
    }

    interface Row {
        long getItemId();

        long getThreadId();

        String getChannel();

        String getRoot();

        String getLatest();

        /** Null if it is not known whether Slack has a reply. */
        @Nullable
        Boolean getAnswered();
    }

    @NativeQuery("""
        SELECT itemId, threadId, channel, root, latest, answered FROM (
          SELECT i.id AS itemId, t.id AS threadId, t.slack_channel_id AS channel, t.slack_thread_ts AS root,
            max(m.slack_ts) AS latest,
            bool_or(m.slack_ts >= :#{#match.from()} AND m.slack_ts < :#{#match.until()}
              AND (:#{#match.anybody()} OR EXISTS (
                SELECT 1 FROM person_view person JOIN integration_server_view provider ON person.server_id=provider.id
                WHERE provider.type='SLACK' AND provider.server_url='https://slack.com' AND person.link_stands
            AND provider.id=(SELECT server_id FROM active_connection WHERE workspace_id=:workspaceId
                AND connection_id=:connectionId AND kind='SLACK' AND provider_team_id=m.slack_team_id)
                  AND person.provider_team_id=m.slack_team_id AND person.provider_user_key=m.author_slack_user_id
                  AND person.account_id = ANY(CAST(:#{#match.accounts()} AS bigint[]))))
              AND position(lower(CAST(:#{#match.words()} AS varchar)) IN lower(m.text)) > 0) AS matched,
            CASE WHEN bool_or(m.slack_ts<>t.slack_thread_ts) THEN true
              WHEN NOT t.has_unstored_reply AND NOT EXISTS (
                SELECT 1 FROM slack.message reply WHERE reply.workspace_id=t.workspace_id
                  AND reply.connection_id=t.connection_id AND reply.slack_team_id=t.slack_team_id
                  AND reply.slack_channel_id=t.slack_channel_id AND reply.slack_thread_ts=t.slack_thread_ts
                  AND reply.slack_ts<>t.slack_thread_ts AND reply.deleted_at IS NULL) THEN false END AS answered
        """ + SlackActivityRepository.TURNS + """
          GROUP BY i.id, t.id
        ) found
        WHERE matched AND (:#{#match.answered()}='' OR CAST(answered AS text)=:#{#match.answered()})
          AND (latest, itemId) < (:#{#cursor.stamp()}, :#{#cursor.item()})
        ORDER BY latest DESC, itemId DESC LIMIT
        """ + BATCH)
    List<Row> page(long workspaceId, long connectionId, String activeTeamId, Window window, Match match, Cursor cursor);

    interface Author {
        long getItemId();

        String getSubject();

        @Nullable
        String getName();

        int getMessages();

        String getFirst();

        String getLast();
    }

    /** Who wrote the readable messages of these threads, in the order in which they joined. */
    @NativeQuery("""
        SELECT i.id AS itemId, m.author_slack_user_id AS subject,
        """ + SlackActivityRepository.AUTHOR_NAME + """
          AS name, count(*) AS messages, min(m.slack_ts) AS first, max(m.slack_ts) AS last
        """ + SlackActivityRepository.TURNS + """
          AND i.id IN (:itemIds) AND btrim(m.author_slack_user_id)<>''
        GROUP BY i.id, m.workspace_id, m.slack_team_id, m.author_slack_user_id, m.author_account_id
        ORDER BY i.id, first
        """)
    List<Author> authors(
            long workspaceId, long connectionId, String activeTeamId, Window window, Collection<Long> itemIds);

    interface Day {
        long getItemId();

        long getThreadId();

        String getSubject();

        @Nullable
        String getName();

        @Nullable
        Long getAccount();

        boolean getOpening();

        String getLatest();
    }

    /**
     * The last readable message of each author on each UTC day of each thread, apart for the first message and for
     * replies. The account is the one that the author linked now, so that a hidden member stays hidden.
     */
    @NativeQuery("""
        SELECT i.id AS itemId, t.id AS threadId, m.author_slack_user_id AS subject,
        """ + SlackActivityRepository.AUTHOR_NAME + """
          AS name,
          (SELECT person.account_id FROM person_view person
             JOIN integration_server_view provider ON person.server_id=provider.id
           WHERE provider.type='SLACK' AND provider.server_url='https://slack.com' AND person.link_stands
            AND provider.id=(SELECT server_id FROM active_connection WHERE workspace_id=:workspaceId
                AND connection_id=:connectionId AND kind='SLACK' AND provider_team_id=m.slack_team_id)
             AND person.provider_team_id=m.slack_team_id
             AND person.provider_user_key=m.author_slack_user_id) AS account,
          (m.slack_ts=t.slack_thread_ts) AS opening, max(m.slack_ts) AS latest
        """ + SlackActivityRepository.TURNS + """
          AND m.slack_ts >= :#{#window.start()} AND i.id IN (:itemIds) AND btrim(m.author_slack_user_id)<>''
        GROUP BY i.id, t.id, m.workspace_id, m.slack_team_id, m.author_slack_user_id, m.author_account_id,
          (m.slack_ts=t.slack_thread_ts), CAST(left(m.slack_ts,10) AS bigint) / 86400
        """)
    List<Day> days(long workspaceId, long connectionId, String activeTeamId, Window window, Collection<Long> itemIds);

    interface Message {
        String getStamp();

        String getAuthor();

        @Nullable
        String getAuthorName();

        String getText();

        boolean getEdited();

        @Nullable
        String getDetails();
    }

    /** The newest {@code size} messages of a thread before the Slack time {@code before}. */
    record Part(String channel, String root, String before, int size) {}

    /** Newest first. */
    @NativeQuery("""
        SELECT m.slack_ts AS stamp, m.author_slack_user_id AS author,
        """ + SlackActivityRepository.AUTHOR_NAME + """
          AS authorName, m.text AS text, m.edited_at IS NOT NULL AS edited, CAST(m.current_details AS text) AS details
        FROM slack.message m JOIN slack.channel c
          ON c.workspace_id=m.workspace_id AND c.slack_channel_id=m.slack_channel_id
        WHERE m.workspace_id=:workspaceId AND c.connection_id=:connectionId AND m.slack_channel_id=:#{#part.channel()}
          AND coalesce(m.slack_thread_ts,m.slack_ts)=:#{#part.root()} AND m.slack_ts ~ '^[0-9]{10}[.][0-9]{6}$'
          AND m.slack_ts >= :#{#part.root()} AND m.slack_ts < :#{#part.before()}
          AND btrim(m.text)<>'' AND btrim(m.author_slack_user_id)<>''
        """ + SlackMessageRepository.MESSAGE_READ_GUARD
            + " ORDER BY m.slack_ts DESC LIMIT :#{#part.size()}")
    List<Message> messages(long workspaceId, long connectionId, String activeTeamId, Part part);

    /** The channels in which the account wrote in a stored thread. */
    @NativeQuery("""
        SELECT DISTINCT slack_channel_id FROM slack.thread
        WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND :accountId=ANY(participant_account_ids)
        """)
    List<String> written(long workspaceId, long connectionId, long accountId);
}

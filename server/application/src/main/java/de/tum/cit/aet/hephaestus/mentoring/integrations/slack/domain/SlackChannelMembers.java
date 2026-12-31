package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The people in a monitored channel who use Hephaestus and linked their Slack account, as Slack last said. It shows a
 * reader who else is there. It never decides who can read: only {@code ChannelReaders} does, and it asks Slack.
 */
@Repository
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
@Transactional(propagation = Propagation.MANDATORY)
public class SlackChannelMembers {
    private final JdbcTemplate jdbc;
    private final OwnerScope owners;

    /** Stores exactly these people. The caller holds the channel row, which carries a proved connection. */
    public void replace(SlackMonitoredChannel channel, Collection<String> slackUserIds) {
        owners.ofWorkspaceJob(channel.getWorkspaceId());
        jdbc.update(
                """
                DELETE FROM slack_channel_member
                WHERE workspace_id=? AND connection_id=? AND slack_team_id=? AND slack_channel_id=?
                  AND NOT slack_user_id = ANY(?)
                """,
                channel.getWorkspaceId(),
                channel.getConnectionId(),
                channel.getSlackTeamId(),
                channel.getSlackChannelId(),
                slackUserIds.toArray(String[]::new));
        insert(channel, slackUserIds);
    }

    /** Adds a person who joined. The caller holds the channel row. */
    public void add(SlackMonitoredChannel channel, String slackUserId) {
        owners.ofWorkspaceJob(channel.getWorkspaceId());
        insert(channel, List.of(slackUserId));
    }

    /** The Slack user ids of the stored people. The caller checked the reader and that the channel shows its members. */
    public List<String> of(SlackMonitoredChannel channel) {
        owners.ofWorkspaceJob(channel.getWorkspaceId());
        return jdbc.query(
                """
                SELECT slack_user_id FROM slack_channel_member
                WHERE workspace_id=? AND connection_id=? AND slack_team_id=? AND slack_channel_id=?
                ORDER BY slack_user_id
                """,
                (row, _) -> Objects.requireNonNull(row.getString(1)),
                channel.getWorkspaceId(),
                channel.getConnectionId(),
                channel.getSlackTeamId(),
                channel.getSlackChannelId());
    }

    private void insert(SlackMonitoredChannel channel, Collection<String> slackUserIds) {
        jdbc.update(
                """
                INSERT INTO slack_channel_member (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_user_id)
                SELECT ?, ?, ?, ?, u FROM unnest(?::text[]) u ON CONFLICT DO NOTHING
                """,
                channel.getWorkspaceId(),
                channel.getConnectionId(),
                channel.getSlackTeamId(),
                channel.getSlackChannelId(),
                slackUserIds.toArray(String[]::new));
    }

    public void remove(SlackMonitoredChannel channel, String slackUserId) {
        owners.ofWorkspaceJob(channel.getWorkspaceId());
        jdbc.update(
                "DELETE FROM slack_channel_member WHERE workspace_id=? AND slack_team_id=? AND slack_channel_id=?"
                        + " AND slack_user_id=?",
                channel.getWorkspaceId(),
                channel.getSlackTeamId(),
                channel.getSlackChannelId(),
                slackUserId);
    }

    /** Everyone in the channel, in every state of it. */
    public void removeAll(long workspaceId, String slackChannelId) {
        owners.ofWorkspaceJob(workspaceId);
        jdbc.update(
                "DELETE FROM slack_channel_member WHERE workspace_id=? AND slack_channel_id=?",
                workspaceId,
                slackChannelId);
    }

    /**
     * Takes these people out of every channel of the workspace. It binds the people and no workspace, because the same
     * transaction can go on to erase what belongs to one of their accounts. The binding of the people ends here.
     */
    public void removePeople(long workspaceId, Collection<PersonIdentity> people) {
        owners.ofPerson(null, people);
        jdbc.update("DELETE FROM slack_channel_member WHERE workspace_id=?" + BOUND, workspaceId);
        owners.ofPerson(null, List.of());
    }

    /** Takes these people out of every channel in every workspace, as {@link #removePeople(long, Collection)}. */
    public void removePeople(Collection<PersonIdentity> people) {
        owners.ofPerson(null, people);
        jdbc.update("DELETE FROM slack_channel_member WHERE TRUE" + BOUND);
        owners.ofPerson(null, List.of());
    }

    /** The policy decides this too. The statement still names its own rows. */
    private static final String BOUND = """
         AND (slack_team_id, slack_user_id) IN (
            SELECT u.slack_team_id, u.slack_user_id FROM public.current_owner_slack_users() u)
        """;
}

package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

/** The rows of {@link SlackChannelMembers}, which binds their owner before each statement. */
interface SlackChannelMemberRepository extends Repository<SlackMonitoredChannel, Long> {
    /** The people whom the policy of the table shows to the bound person. The statement still names its own rows. */
    String BOUND_PEOPLE = """
         (slack_team_id, slack_user_id) IN (
            SELECT u.slack_team_id, u.slack_user_id FROM public.current_owner_slack_users() u)
        """;

    @NativeQuery("""
        SELECT slack_user_id FROM slack.channel_member
        WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND slack_team_id=:teamId
          AND slack_channel_id=:channelId
        ORDER BY slack_user_id
        """)
    List<String> users(long workspaceId, long connectionId, String teamId, String channelId);

    @Modifying
    @NativeQuery("""
        INSERT INTO slack.channel_member (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_user_id)
        SELECT :workspaceId, :connectionId, :teamId, :channelId, u FROM unnest(CAST(:users AS text[])) u
        ON CONFLICT DO NOTHING
        """)
    void insert(long workspaceId, long connectionId, String teamId, String channelId, String[] users);

    @Modifying
    @NativeQuery("""
        DELETE FROM slack.channel_member
        WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND slack_team_id=:teamId
          AND slack_channel_id=:channelId AND NOT slack_user_id = ANY(CAST(:users AS text[]))
        """)
    void deleteOthers(long workspaceId, long connectionId, String teamId, String channelId, String[] users);

    @Modifying
    @NativeQuery("""
        DELETE FROM slack.channel_member
        WHERE workspace_id=:workspaceId AND slack_team_id=:teamId AND slack_channel_id=:channelId
          AND slack_user_id=:user
        """)
    void delete(long workspaceId, String teamId, String channelId, String user);

    @Modifying
    @NativeQuery("DELETE FROM slack.channel_member WHERE workspace_id=:workspaceId AND slack_channel_id=:channelId")
    void deleteChannel(long workspaceId, String channelId);

    @Modifying
    @NativeQuery("DELETE FROM slack.channel_member WHERE workspace_id=:workspaceId AND" + BOUND_PEOPLE)
    void deleteBoundPeople(long workspaceId);

    @WorkspaceAgnostic("A person who unlinks Slack leaves the lists of every workspace")
    @Modifying
    @NativeQuery("DELETE FROM slack.channel_member WHERE" + BOUND_PEOPLE)
    void deleteBoundPeopleEverywhere();
}

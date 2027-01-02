package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The rows of {@link SlackChannelMembers}, which binds their owner before each statement. */
@Transactional(readOnly = true)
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
    List<String> users(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId,
            @Param("channelId") String channelId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        INSERT INTO slack.channel_member (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_user_id)
        SELECT :workspaceId, :connectionId, :teamId, :channelId, u FROM unnest(CAST(:users AS text[])) u
        ON CONFLICT DO NOTHING
        """)
    void insert(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId,
            @Param("channelId") String channelId,
            @Param("users") String[] users);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        DELETE FROM slack.channel_member
        WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND slack_team_id=:teamId
          AND slack_channel_id=:channelId AND NOT slack_user_id = ANY(CAST(:users AS text[]))
        """)
    void deleteOthers(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId,
            @Param("channelId") String channelId,
            @Param("users") String[] users);

    @Transactional
    @Modifying
    @NativeQuery("""
        DELETE FROM slack.channel_member
        WHERE workspace_id=:workspaceId AND slack_team_id=:teamId AND slack_channel_id=:channelId
          AND slack_user_id=:user
        """)
    void delete(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("channelId") String channelId,
            @Param("user") String user);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("DELETE FROM slack.channel_member WHERE workspace_id=:workspaceId AND slack_channel_id=:channelId")
    void deleteChannel(@Param("workspaceId") long workspaceId, @Param("channelId") String channelId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        DELETE FROM slack.team_member
        WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND slack_team_id=:teamId
        AND slack_user_id=:user AND (:removed OR guest<>:guest)
        """)
    void invalidateMember(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId,
            @Param("user") String user,
            @Param("removed") boolean removed,
            @Param("guest") boolean guest);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            DELETE FROM slack.team_member
            WHERE workspace_id=:workspaceId AND slack_team_id=:team AND slack_user_id IN (:users)
            """)
    void deleteTeamMembers(
            @Param("workspaceId") long workspaceId,
            @Param("team") String team,
            @Param("users") Collection<String> users);

    /** The end of a connection keeps its row, so no cascade removes its people. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("DELETE FROM slack.team_member WHERE workspace_id=:workspaceId")
    void deleteTeams(@Param("workspaceId") long workspaceId);

    @WorkspaceAgnostic("A person who unlinks Slack leaves every stored team")
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("DELETE FROM slack.team_member WHERE" + BOUND_PEOPLE)
    void deleteTeamMembersEverywhere();

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            DELETE FROM slack.channel_member
            WHERE workspace_id=:workspaceId AND slack_team_id=:team AND slack_user_id IN (:users)
            """)
    void deleteMembers(
            @Param("workspaceId") long workspaceId,
            @Param("team") String team,
            @Param("users") Collection<String> users);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("A person who unlinks Slack leaves the lists of every workspace")
    @Modifying
    @NativeQuery("DELETE FROM slack.channel_member WHERE" + BOUND_PEOPLE)
    void deleteBoundPeopleEverywhere();
}

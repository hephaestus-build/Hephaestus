package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Channel membership at the last complete sync, with joins and removals applied as Slack delivers them.
 */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
@Transactional(propagation = Propagation.MANDATORY)
public class SlackChannelMembers {
    private final SlackChannelMemberRepository rows;
    private final OwnerScope owners;

    /** Stores exactly these people. The caller holds the channel row, which carries a proved connection. */
    public void replace(SlackMonitoredChannel channel, Collection<String> slackUserIds) {
        owners.ofWorkspaceJob(channel.getWorkspaceId());
        var users = slackUserIds.toArray(String[]::new);
        rows.deleteOthers(
                channel.getWorkspaceId(),
                connection(channel),
                channel.getSlackTeamId(),
                channel.getSlackChannelId(),
                users);
        rows.insert(
                channel.getWorkspaceId(),
                connection(channel),
                channel.getSlackTeamId(),
                channel.getSlackChannelId(),
                users);
    }

    /** A notification can withdraw access. Only the complete directory read can grant it. */
    public void invalidateMember(
            long workspace, long connection, String team, String user, boolean removed, boolean guest) {
        owners.ofWorkspaceJob(workspace);
        rows.invalidateMember(workspace, connection, team, user, removed, guest);
    }

    /** Adds a person who joined. The caller holds the channel row. */
    public void add(SlackMonitoredChannel channel, String slackUserId) {
        owners.ofWorkspaceJob(channel.getWorkspaceId());
        rows.insert(
                channel.getWorkspaceId(),
                connection(channel),
                channel.getSlackTeamId(),
                channel.getSlackChannelId(),
                new String[] {slackUserId});
    }

    /** The Slack user ids of the stored people. The caller checked the reader and that the channel shows its members. */
    public List<String> of(SlackMonitoredChannel channel) {
        owners.ofWorkspaceJob(channel.getWorkspaceId());
        return rows.users(
                channel.getWorkspaceId(), connection(channel), channel.getSlackTeamId(), channel.getSlackChannelId());
    }

    public void remove(SlackMonitoredChannel channel, String slackUserId) {
        owners.ofWorkspaceJob(channel.getWorkspaceId());
        rows.delete(channel.getWorkspaceId(), channel.getSlackTeamId(), channel.getSlackChannelId(), slackUserId);
    }

    /** Everyone in the channel, in every state of it. */
    public void removeAll(long workspaceId, String slackChannelId) {
        owners.ofWorkspaceJob(workspaceId);
        rows.deleteChannel(workspaceId, slackChannelId);
    }

    /** A withdrawal from one workspace also invalidates its member lists. */
    public void removePeople(long workspaceId, String team, Collection<String> users) {
        if (users.isEmpty()) return;
        owners.inWorkspaceJob(workspaceId, () -> {
            rows.deleteMembers(workspaceId, team, users);
            rows.deleteTeamMembers(workspaceId, team, users);
        });
    }

    /** The people of each Slack team that the workspace stored, in every connection of it. */
    public void removeTeams(long workspaceId) {
        owners.inWorkspaceJob(workspaceId, () -> rows.deleteTeams(workspaceId));
    }

    /** An account unlink affects every workspace that holds the identity. Its transaction can carry the account already. */
    public void removePeople(long account, Collection<PersonIdentity> people) {
        owners.ofPerson(account, people);
        rows.deleteBoundPeopleEverywhere();
        rows.deleteTeamMembersEverywhere();
        owners.ofPerson(account, List.of());
    }

    private static long connection(SlackMonitoredChannel channel) {
        return Objects.requireNonNull(channel.getConnectionId());
    }
}

package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackMemberLists;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Keeps channel membership independent of whether the person has linked a Slack account. Nobody is stored
 * before the channel was told so ({@code readersNoticeAt}), after an opt-out or after a removal of the person.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackChannelMemberService implements SlackMemberLists {
    private final SlackChannelLocks locks;
    private final SlackMonitoredChannelRepository channels;
    private final SlackChannelMembers members;
    private final SlackLinkedPeople people;
    private final SlackParticipantConsentGate consent;
    private final MessageTeams teams;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void store(SlackMonitoredChannel asked, List<String> users, Instant askedAt, boolean publicChannel) {
        var channel = locks.hold(asked.getWorkspaceId(), asked.getSlackChannelId())
                .filter(SlackChannelMemberService::told)
                .orElse(null);
        // Someone left while Slack answered, so a page can still name them. The next read stores the list.
        if (channel == null || !later(askedAt, channel.getMemberLeftAt())) return;
        var included = admitted(channel, users);
        members.replace(channel, included);
        channel.setPublicChannel(publicChannel);
        channel.setMembersComplete(included.size() == users.size());
        channel.setMembersReadAt(askedAt);
    }

    @Transactional
    public void onJoined(long workspaceId, String teamId, JsonNode event) {
        Instant at = SlackTs.toInstant(event.path("event_ts").asString(""));
        String user = event.path("user").asString("");
        if (at == null || teamId.isBlank() || user.isBlank()) return;
        people.hold(teamId, List.of(user));
        hold(workspaceId, teamId, event)
                // Without a complete list, one person would look like the only member.
                .filter(channel -> channel.getMembersReadAt() != null)
                // An event can come late. A person who left after it must not come back.
                .filter(channel -> later(at, channel.getMemberLeftAt()))
                .ifPresent(channel -> {
                    if (consent.admitMember(workspaceId, teamId, user)) members.add(channel, user);
                    else channel.setMembersComplete(false);
                });
    }

    @Transactional
    public void onLeft(Receiver receiver, String teamId, JsonNode event) {
        String user = event.path("user").asString("");
        if (user.isBlank()) return;
        teams.findActive(receiver.workspaceId())
                .filter(team ->
                        team.teamId().equals(teamId) && team.connection().connectionId() == receiver.connectionId())
                .flatMap(team -> hold(receiver.workspaceId(), teamId, event))
                .ifPresent(channel -> {
                    members.remove(channel, user);
                    channel.setMemberLeftAt(channels.databaseNow());
                });
    }

    private Optional<SlackMonitoredChannel> hold(long workspaceId, String teamId, JsonNode event) {
        return locks.hold(workspaceId, event.path("channel").asString(""))
                .filter(channel -> channel.getSlackTeamId().equals(teamId))
                .filter(SlackChannelMemberService::told);
    }

    private static boolean told(SlackMonitoredChannel channel) {
        return channel.getConsentState() == ConsentState.ACTIVE
                && channel.getReadersNoticeAt() != null
                && channel.getConnectionId() != null;
    }

    private static boolean later(Instant at, @Nullable Instant left) {
        return left == null || at.isAfter(left);
    }

    /** Takes every decision before the first row: an opt-out holds its decision and then deletes the row. */
    private List<String> admitted(SlackMonitoredChannel channel, List<String> linked) {
        return linked.stream()
                .filter(user -> consent.admitMember(channel.getWorkspaceId(), channel.getSlackTeamId(), user))
                .toList();
    }
}

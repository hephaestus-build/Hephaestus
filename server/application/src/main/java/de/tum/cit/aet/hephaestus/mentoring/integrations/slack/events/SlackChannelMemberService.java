package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Collection;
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
 * Keeps who is in a monitored channel, only of people who use Hephaestus and linked their Slack account. Nobody is stored
 * before the channel was told so ({@code readersNoticeAt}), after an opt-out or after a removal of the person.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackChannelMemberService {
    private final SlackChannelLocks locks;
    private final SlackMonitoredChannelRepository channels;
    private final SlackChannelMembers members;
    private final SlackConversationIdentityResolver subjects;
    private final AccountIdentityQuery identities;
    private final SlackParticipantConsentGate consent;
    private final Removals removals;
    private final MessageTeams teams;

    /**
     * The people among these who use Hephaestus and linked this Slack account. A removal of one of them waits until the
     * caller's transaction ends. Call it before the channel row is locked, because a removal takes the people first.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> holdLinked(String team, Collection<String> slackUserIds) {
        if (slackUserIds.isEmpty()) return List.of();
        long provider =
                subjects.nativeSubject(team, slackUserIds.iterator().next()).providerId();
        var linked = identities.resolveActiveAccountIds(provider, slackUserIds, team).keySet().stream()
                .sorted()
                .toList();
        if (!linked.isEmpty())
            removals.holdBeforeAdmission(linked.stream()
                    .map(user -> new PersonIdentity(provider, user, team))
                    .toList());
        return linked;
    }

    /**
     * Stores the whole answer of Slack. The caller holds the people ({@link #holdLinked}) and then the channel row.
     *
     * @param askedAt before the first question to Slack
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void store(SlackMonitoredChannel asked, List<String> linked, Instant askedAt) {
        var channel = channels.findForUpdate(asked.getWorkspaceId(), asked.getSlackChannelId())
                .filter(SlackChannelMemberService::told)
                .orElse(null);
        // Someone left while Slack answered, so a page can still name them. The next read stores the list.
        if (channel == null || !later(askedAt, channel.getMemberLeftAt())) return;
        members.replace(channel, admitted(channel, linked));
        channel.setMembersReadAt(askedAt);
    }

    @Transactional
    public void onJoined(long workspaceId, String teamId, JsonNode event) {
        Instant at = SlackTs.toInstant(event.path("event_ts").asString(""));
        String user = event.path("user").asString("");
        if (at == null || teamId.isBlank() || user.isBlank()) return;
        var linked = holdLinked(teamId, List.of(user));
        if (linked.isEmpty()) return;
        hold(workspaceId, teamId, event)
                // Without a complete list, one person would look like the only member.
                .filter(channel -> channel.getMembersReadAt() != null)
                // An event can come late. A person who left after it must not come back.
                .filter(channel -> later(at, channel.getMemberLeftAt()))
                .ifPresent(channel -> admitted(channel, linked).forEach(one -> members.add(channel, one)));
    }

    @Transactional
    public void onLeft(String teamId, JsonNode event) {
        String user = event.path("user").asString("");
        if (user.isBlank()) return;
        teams.findWorkspaceId(teamId)
                .flatMap(workspaceId -> hold(workspaceId, teamId, event))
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

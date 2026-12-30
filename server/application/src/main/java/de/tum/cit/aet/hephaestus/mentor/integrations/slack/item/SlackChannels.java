package de.tum.cit.aet.hephaestus.mentor.integrations.slack.item;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackThreadRows;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.item.SlackChannelDTO.SlackChannelMemberDTO;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.item.SlackChannelDTO.SlackChannelMembersDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.people.PersonKeys;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/** The monitored channels in which one reader can read a thread, and who is there. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackChannels {
    private final ChannelReaders readers;
    private final SlackMonitoredChannelRepository channels;
    private final SlackThreadRows rows;
    private final SlackChannelMembers members;
    private final AccountIdentityQuery identities;
    private final GitProviderRegistry providers;
    private final PersonKeys people;
    private final TransactionOperations transactions;

    record OpenChannel(SlackMonitoredChannel channel, boolean restricted) {}

    /** A channel that is paused, archived or closed to the reader is left out, and nothing says that there is one. */
    List<OpenChannel> of(long workspaceId, long accountId, ChannelReaders.Open open) {
        if (open.channels().isEmpty()) return List.of();
        return Objects.requireNonNull(transactions.execute(status -> {
            var written = new HashMap<Long, Set<String>>();
            return channels.findByWorkspaceIdAndConsentState(workspaceId, ConsentState.ACTIVE).stream()
                    // Until the channel was told, a reader sees only the threads that they wrote in.
                    .filter(channel -> channel.getReadersNoticeAt() != null
                            || (channel.getConnectionId() != null
                                    && written.computeIfAbsent(
                                                    channel.getConnectionId(),
                                                    id -> Set.copyOf(rows.written(workspaceId, id, accountId)))
                                            .contains(channel.getSlackChannelId())))
                    .flatMap(channel -> open.channels().stream()
                            .filter(found -> Objects.equals(found.connectionId(), channel.getConnectionId())
                                    && found.teamId().equals(channel.getSlackTeamId())
                                    && found.channelId().equals(channel.getSlackChannelId()))
                            .map(found -> new OpenChannel(channel, found.restricted())))
                    .toList();
        }));
    }

    @Transactional(propagation = Propagation.NEVER)
    public List<SlackChannelDTO> list(long workspaceId, long accountId) {
        return of(workspaceId, accountId, readers.open(workspaceId, accountId)).stream()
                .map(readable -> SlackChannelDTO.from(readable.channel(), readable.restricted()))
                .sorted(Comparator.comparing(SlackChannelDTO::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(SlackChannelDTO::id))
                .toList();
    }

    @Transactional(propagation = Propagation.NEVER)
    public SlackChannelMembersDTO members(long workspaceId, long accountId, String channelId) {
        var chosen = of(workspaceId, accountId, readers.open(workspaceId, accountId)).stream()
                .map(OpenChannel::channel)
                .filter(channel -> channel.getId().toString().equals(channelId))
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Channel", channelId));
        return Objects.requireNonNull(transactions.execute(status -> {
            // A pause or a new read can have come since Slack answered.
            var channel = channels.findByWorkspaceIdAndSlackChannelId(workspaceId, chosen.getSlackChannelId())
                    .filter(current -> current.getConsentState() == ConsentState.ACTIVE
                            && current.getReadersNoticeAt() != null
                            && current.getMembersReadAt() != null)
                    .orElse(null);
            var provider = providers.findProviderId("SLACK", "https://slack.com");
            if (channel == null || provider.isEmpty()) return new SlackChannelMembersDTO(null, List.of());
            // Only somebody whom the workspace shows now, and whose Slack account still belongs to them.
            var standing = people.standing(workspaceId, List.of());
            var shown = identities
                    .resolveActiveAccountIds(provider.get(), members.of(channel), channel.getSlackTeamId())
                    .values()
                    .stream()
                    .distinct()
                    .filter(account -> !standing.withheld().contains(account))
                    .flatMap(account -> Stream.ofNullable(standing.members().get(account))
                            .map(member -> new SlackChannelMemberDTO(
                                    PersonKeys.ofMember(account), member.displayName(), member.avatarUrl())))
                    .sorted(Comparator.comparing(
                                    SlackChannelMemberDTO::name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                            .thenComparing(SlackChannelMemberDTO::personKey))
                    .collect(Collectors.toUnmodifiableList());
            return new SlackChannelMembersDTO(channel.getMembersReadAt(), shown);
        }));
    }
}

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
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.item.SlackChannelDTO.SlackMembershipsDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.people.PersonKeys;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
            var channel = withMembers(workspaceId, chosen);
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

    /**
     * One entry for each Slack account that one of these people linked in a team of the workspace, with the channels
     * of {@link #list} whose members are known and name that account. A key {@code me} is the reader. Somebody whom the
     * workspace does not show, or who linked no such account, has no entry.
     */
    @Transactional(propagation = Propagation.NEVER)
    public List<SlackMembershipsDTO> memberships(long workspaceId, long accountId, List<String> keys) {
        if (keys.isEmpty() || keys.size() > MOST_PEOPLE)
            throw new InvalidInputException("Choose 1 to " + MOST_PEOPLE + " people.");
        var wanted = keys.stream()
                .map(key -> key.equals("me") ? PersonKeys.ofMember(accountId) : key)
                .filter(key -> key.matches("member[.][0-9]{1,18}"))
                .map(key -> Long.valueOf(key.substring(key.indexOf('.') + 1)))
                .collect(Collectors.toSet());
        var provider = providers.findProviderId("SLACK", "https://slack.com");
        if (wanted.isEmpty() || provider.isEmpty()) return List.of();
        var readable = of(workspaceId, accountId, readers.open(workspaceId, accountId));
        return Objects.requireNonNull(transactions.execute(status -> {
            var standing = people.standing(workspaceId, List.of(), accountId);
            var shown = wanted.stream()
                    .filter(account -> !standing.withheld().contains(account)
                            && (standing.members().containsKey(account) || account.equals(standing.own())))
                    .collect(Collectors.toSet());
            if (shown.isEmpty()) return List.<SlackMembershipsDTO>of();
            var teams = channels.findByWorkspaceIdAndConsentState(workspaceId, ConsentState.ACTIVE).stream()
                    .map(SlackMonitoredChannel::getSlackTeamId)
                    .collect(Collectors.toSet());
            var found = new TreeMap<Link, List<String>>();
            identities
                    .activeLinksForAccounts(shown)
                    .forEach((account, links) -> links.stream()
                            .filter(link -> link.providerId().equals(provider.get())
                                    && link.providerTeamId() != null
                                    && teams.contains(link.providerTeamId()))
                            .forEach(link -> found.put(
                                    new Link(account, link.providerTeamId(), link.providerUserKey()),
                                    new ArrayList<>())));
            for (var open : readable) {
                var channel = withMembers(workspaceId, open.channel());
                if (channel == null) continue;
                var inside = Set.copyOf(members.of(channel));
                found.forEach((link, ids) -> {
                    if (link.team().equals(channel.getSlackTeamId()) && inside.contains(link.user()))
                        ids.add(channel.getId().toString());
                });
            }
            return found.entrySet().stream()
                    .map(entry -> new SlackMembershipsDTO(
                            PersonKeys.ofMember(entry.getKey().account()),
                            entry.getValue().stream().sorted().toList()))
                    .toList();
        }));
    }

    private static final int MOST_PEOPLE = 50;

    private record Link(long account, String team, String user) implements Comparable<Link> {
        private static final Comparator<Link> ORDER = Comparator.comparingLong(Link::account)
                .thenComparing(Link::team)
                .thenComparing(Link::user);

        @Override
        public int compareTo(Link other) {
            return ORDER.compare(this, other);
        }
    }

    /**
     * The channel as it is now, if it shows its members. A pause or a new read can have come since Slack answered.
     * The caller holds a transaction.
     */
    private @Nullable SlackMonitoredChannel withMembers(long workspaceId, SlackMonitoredChannel chosen) {
        return channels.findByWorkspaceIdAndSlackChannelId(workspaceId, chosen.getSlackChannelId())
                .filter(current -> current.getConsentState() == ConsentState.ACTIVE
                        && current.getReadersNoticeAt() != null
                        && current.getMembersReadAt() != null)
                .orElse(null);
    }
}

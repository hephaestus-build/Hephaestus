package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRows;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackChannelDTO.SlackChannelMemberDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackChannelDTO.SlackChannelMembersDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackChannelDTO.SlackChannelMembershipDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackChannelDTO.SlackMembershipsDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService.Listed;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonDTO.PersonAccountDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonKeys;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups.AccountMemberships;
import de.tum.cit.aet.hephaestus.context.queries.people.WorkPlaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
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
    private final WorkPlaces places;
    private final PeopleService people;
    private final ToolGroups tools;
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
    public SlackChannelMembersDTO members(long workspaceId, long accountId, String channelId, @Nullable String q) {
        var chosen = of(workspaceId, accountId, readers.open(workspaceId, accountId)).stream()
                .map(OpenChannel::channel)
                .filter(channel -> channel.getId().toString().equals(channelId))
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Channel", channelId));
        var provider = providers.findServerId("SLACK", "https://slack.com");
        var inside = Objects.requireNonNull(transactions.execute(status -> {
            var channel = withMembers(workspaceId, chosen);
            if (channel == null || provider.isEmpty()) return new Inside(null, List.of());
            var users = Set.copyOf(members.of(channel));
            // Only an account that still belongs to the person who linked it.
            var accounts = Set.copyOf(identities
                    .resolveActiveAccountIds(provider.get(), users, channel.getSlackTeamId())
                    .values());
            return new Inside(
                    channel.getMembersReadAt(),
                    links(accounts, provider.get(), Set.of(channel.getSlackTeamId())).stream()
                            .filter(link -> users.contains(link.user()))
                            .toList());
        }));
        if (inside.links().isEmpty()) return new SlackChannelMembersDTO(inside.readAt(), List.of());
        var view = view(workspaceId, accountId);
        var keys = inside.links().stream().map(Link::accountKey).collect(Collectors.toSet());
        var words = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        var shown = people
                .named(
                        view.seen(),
                        view.reader(),
                        inside.links().stream()
                                .map(link -> PersonKeys.ofMember(link.account()))
                                .collect(Collectors.toSet()))
                .stream()
                .map(Listed::person)
                .filter(person -> words.isEmpty() || PeopleService.matches(person, words))
                .map(person -> new SlackChannelMemberDTO(
                        person,
                        person.accounts().stream()
                                .map(PersonAccountDTO::key)
                                .filter(keys::contains)
                                .map(SlackChannelMembershipDTO::new)
                                .toList()))
                .filter(row -> !row.memberships().isEmpty())
                .sorted(Comparator.comparing(
                                (SlackChannelMemberDTO row) -> row.person().name(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(row -> row.person().key()))
                .toList();
        return new SlackChannelMembersDTO(inside.readAt(), shown);
    }

    private record Inside(@Nullable Instant readAt, List<Link> links) {}

    /**
     * One entry for each Slack account that one of these people linked in a team of the workspace, with the channels
     * of {@link #list} whose members are known and name that account. A key {@code me} is the reader. Somebody whom the
     * workspace does not show, or who linked no such account, has no entry.
     */
    @Transactional(propagation = Propagation.NEVER)
    public List<SlackMembershipsDTO> memberships(long workspaceId, long accountId, List<String> keys) {
        var seen = tools.memberships(view(workspaceId, accountId), keys).stream()
                .filter(entry -> entry.personKey().matches("member[.][0-9]{1,18}"))
                .collect(Collectors.toMap(
                        AccountMemberships::accountKey, AccountMemberships::personKey, (first, second) -> first));
        var provider = providers.findServerId("SLACK", "https://slack.com");
        if (seen.isEmpty() || provider.isEmpty()) return List.of();
        var readable = of(workspaceId, accountId, readers.open(workspaceId, accountId));
        return Objects.requireNonNull(transactions.execute(status -> {
            var teams = channels.findByWorkspaceIdAndConsentState(workspaceId, ConsentState.ACTIVE).stream()
                    .map(SlackMonitoredChannel::getSlackTeamId)
                    .collect(Collectors.toSet());
            var accounts = seen.values().stream()
                    .map(key -> Long.valueOf(key.substring(key.indexOf('.') + 1)))
                    .collect(Collectors.toSet());
            var found = new TreeMap<Link, List<String>>();
            links(accounts, provider.get(), teams).stream()
                    .filter(link -> PersonKeys.ofMember(link.account()).equals(seen.get(link.accountKey())))
                    .forEach(link -> found.put(link, new ArrayList<>()));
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
                            entry.getKey().accountKey(),
                            entry.getValue().stream().sorted().toList()))
                    .toList();
        }));
    }

    /**
     * What this reader sees of the people. Inside Slack an admin is a reader like everybody: nobody who is hidden, and
     * nothing that the workspace stores about a person.
     */
    private ToolGroups.View view(long workspaceId, long accountId) {
        var reader = new PeopleService.Reader(accountId, true, false);
        return new ToolGroups.View(IntegrationKind.SLACK, reader, places.seen(workspaceId, reader));
    }

    /** The Slack accounts that these people linked in these teams, each with the key that a person's row gives it. */
    private List<Link> links(Set<Long> accounts, long provider, Set<String> teams) {
        var linked = identities.activeLinksForAccounts(accounts);
        var named = linked.values().stream()
                .flatMap(List::stream)
                .filter(link -> link.serverId().equals(provider)
                        && link.providerTeamId() != null
                        && teams.contains(link.providerTeamId()))
                .toList();
        var profiles = providers.profiles(named.stream().map(SlackChannels::key).toList());
        return linked.entrySet().stream()
                .flatMap(entry -> entry.getValue().stream()
                        .filter(named::contains)
                        .map(link -> new Link(
                                entry.getKey(),
                                link.providerTeamId(),
                                link.providerUserKey(),
                                PlaceReader.key(
                                        IntegrationKind.SLACK,
                                        "account",
                                        GitProviderRegistry.referenceId(link, profiles.get(key(link)))))))
                .toList();
    }

    private static GitProviderRegistry.IdentityKey key(AccountIdentityQuery.IdentityView link) {
        return new GitProviderRegistry.IdentityKey(link.serverId(), link.providerUserKey(), link.providerTeamId());
    }

    private record Link(long account, String team, String user, String accountKey) implements Comparable<Link> {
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

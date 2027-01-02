package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository.Candidate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository.Cursor;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository.Window;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRows;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRows.Day;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/** Who wrote in which thread on which day, for the threads that {@link ChannelReaders} opens to the reader. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackWorkActivity implements WorkActivityReader {
    private final ChannelReaders readers;
    private final MessageTeams teams;
    private final SlackActivityRepository activity;
    private final SlackThreadRepository threads;
    private final SlackThreadRows rows;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Override
    public boolean covers(IntegrationKind tool) {
        return IntegrationKind.SLACK.equals(tool);
    }

    @Override
    public Found activity(long workspaceId, long accountId, Instant from, Instant to) {
        var now = clock.instant();
        if (accountId <= 0 || !from.isBefore(to) || from.isAfter(now)) return Found.NOTHING;
        // One question to Slack for the whole answer. A channel that it does not open never reaches a query.
        var open = readers.open(workspaceId, accountId);
        var events = new ArrayList<Event>();
        open.channels().stream()
                .collect(Collectors.groupingBy(ChannelReaders.Channel::connectionId))
                .forEach((connection, inside) -> teams.findUse(workspaceId, connection)
                        .allowed()
                        .filter(team -> !team.teamId().isBlank())
                        .ifPresent(team -> {
                            var window = new Window(
                                    accountId,
                                    inside.stream()
                                            .filter(channel -> channel.teamId().equals(team.teamId()))
                                            .map(ChannelReaders.Channel::channelId)
                                            .toList(),
                                    stamp(from),
                                    stamp(to.isAfter(now) ? now.plusNanos(1) : to),
                                    false,
                                    true,
                                    List.of());
                            events.addAll(events(team, window, open));
                        }));
        return new Found(
                events,
                open.unanswered().stream().map(SlackWorkActivity::origin).collect(Collectors.toSet()));
    }

    private List<Event> events(MessageTeam team, Window window, ChannelReaders.Open open) {
        long workspace = team.workspaceId();
        long connection = team.connection().connectionId();
        var events = new ArrayList<Event>();
        var cursor = new Cursor(window.end(), 0);
        while (true) {
            var before = cursor;
            var page = Objects.requireNonNull(transactions.execute(status -> {
                var candidates = activity.page(workspace, connection, team.teamId(), window, before);
                var ids = candidates.stream().map(Candidate::getThreadId).toList();
                if (ids.isEmpty()) return candidates;
                var checked = open.recheck(ids);
                var whole = Set.copyOf(threads.whole(workspace, connection, team.teamId(), ids));
                var items = candidates.stream()
                        .filter(row -> whole.contains(row.getThreadId()))
                        .filter(row -> {
                            var grant = checked.get(row.getThreadId());
                            return grant != null && team.equals(grant.team());
                        })
                        .map(Candidate::getItemId)
                        .toList();
                if (!items.isEmpty())
                    rows.days(workspace, connection, team.teamId(), window, items)
                            .forEach(day -> events.add(event(workspace, connection, day)));
                return candidates;
            }));
            if (page.size() < SlackActivityRepository.BATCH) return events;
            cursor = new Cursor(page.getLast().getLatest(), page.getLast().getItemId());
        }
    }

    private static Event event(long workspace, long connection, Day day) {
        var origin = origin(connection);
        var item = new ItemRef(workspace, day.getItemId(), ThreadEvents.THREAD, connection);
        return new Event(
                item,
                origin,
                author(origin, day),
                day.getOpening() ? "CREATED" : "REPLIED",
                Objects.requireNonNull(SlackTs.toInstant(day.getLatest())));
    }

    /** Null without a link. A linked person without a name keeps the account, so that a hidden one is left out. */
    private static PlaceReader.@Nullable Person author(Origin origin, Day day) {
        var account = day.getAccount();
        if (account == null) return null;
        var reference = origin.person(
                day.getName() == null ? "account:" + account : day.getSubject(), null, day.getName(), null);
        return new PlaceReader.Person(
                PlaceReader.key(IntegrationKind.SLACK, "account", reference.id()), reference, false, account);
    }

    /** Slack counts microseconds, so a bound between two of them moves up to the next one. */
    private static String stamp(Instant time) {
        return SlackTs.ofInstant(time.isBefore(Instant.EPOCH) ? Instant.EPOCH : time.plusNanos(999));
    }

    private static Origin origin(long connection) {
        return Origin.connection(connection, IntegrationKind.SLACK, "https://slack.com");
    }
}

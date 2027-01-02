package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository.Cursor;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository.Turn;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository.Window;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.queries.spi.WorkDetailReader;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackActivityReader implements SourceActivityReader, WorkDetailReader {
    private final SlackActivityRepository rows;
    private final SlackThreadRepository threads;
    private final MessageTeams teams;
    private final ChannelReaders readers;
    private final TransactionOperations transactions;
    private final Clock clock;

    @Override
    public List<Entry> activity(Query query) {
        if (query.accountId() <= 0 || query.limit() <= 0) return List.of();
        var accounts = query.team() == null
                ? List.<Long>of()
                : List.copyOf(query.team().accountIds());
        if (query.team() != null && accounts.isEmpty()) return List.of();
        var end = query.to();
        var now = clock.instant();
        if (query.from().isAfter(now) || !query.from().isBefore(end)) return List.of();
        String start = ceiling(query.from());
        String stop = ceiling(end.isAfter(now) ? now.plusNanos(1) : end);
        if (start.compareTo(stop) >= 0) return List.of();
        // One question to Slack for the whole answer. A channel that it does not open never reaches a query.
        var open = readers.open(query.workspaceId(), query.accountId());
        var entries = new ArrayList<Entry>();
        for (long connection : rows.connections(query.workspaceId())) {
            if (query.source() != null && !Long.toString(connection).equals(query.source())) continue;
            var team = teams.findUse(query.workspaceId(), connection).allowed().orElse(null);
            if (team == null || team.teamId().isBlank()) continue;
            var channels = open.channels().stream()
                    .filter(channel -> channel.connectionId() == connection
                            && channel.teamId().equals(team.teamId()))
                    .map(ChannelReaders.Channel::channelId)
                    .toList();
            if (channels.isEmpty()) continue;
            var window = new Window(query.accountId(), channels, start, stop, query.own(), query.daily(), accounts);
            entries.addAll(page(team, query, window, open));
        }
        return entries.stream()
                .sorted(Comparator.comparing(
                                (Entry e) -> e.occurrences().getFirst().occurredAt())
                        .thenComparingLong(e -> e.item().itemId())
                        .reversed())
                .limit(query.limit())
                .toList();
    }

    // Slack uses microseconds. A cursor from a different tool can fall between two Slack timestamps.
    private static String ceiling(Instant time) {
        if (time.isBefore(Instant.EPOCH)) return SlackTs.ofInstant(Instant.EPOCH);
        return SlackTs.ofInstant(time.plusNanos(999));
    }

    private List<Entry> page(MessageTeam team, Query query, Window window, ChannelReaders.Open open) {
        var before = query.before();
        var cursor =
                before == null || before.at().isAfter(query.to()) || before.at().isAfter(clock.instant())
                        ? new Cursor(window.end(), 0)
                        : new Cursor(
                                ceiling(before.at()),
                                before.at().equals(before.at().truncatedTo(ChronoUnit.MICROS)) ? before.itemId() : 0);
        var selected = new ArrayList<Entry>();
        while (selected.size() < query.limit()) {
            var candidates =
                    rows.page(team.workspaceId(), team.connection().connectionId(), team.teamId(), window, cursor);
            if (candidates.isEmpty()) break;
            var batch = new HashMap<Long, Long>();
            for (var candidate : candidates) batch.put(candidate.getThreadId(), candidate.getItemId());
            var current = admitted(team, window, batch, 0, 20, () -> open.recheck(batch.keySet()));
            for (var candidate : candidates) {
                var entry = current.get(candidate.getThreadId());
                if (entry != null
                        && candidate
                                .getLatest()
                                .equals(SlackTs.ofInstant(
                                        entry.occurrences().getFirst().occurredAt()))) {
                    selected.add(entry);
                    if (selected.size() == query.limit()) break;
                }
            }
            if (candidates.size() < SlackActivityRepository.BATCH) break;
            var last = candidates.getLast();
            cursor = new Cursor(last.getLatest(), last.getItemId());
        }
        return selected;
    }

    @Override
    public Optional<Detail> detail(
            ItemRef item, long accountId, ProviderReference.Visible reference, @Nullable String revision) {
        return history(item, accountId, reference, revision, FIRST)
                .map(page -> new Detail(page.events(), page.earlier(), null, null, null));
    }

    @Override
    public Optional<HistoryPage> history(
            ItemRef item, long accountId, ProviderReference.Visible reference, @Nullable String revision, Page page) {
        var connection = item.connectionId();
        var thread = threads.threadId(item);
        if (connection == null
                || thread == null
                || accountId <= 0
                || revision != null
                || !ThreadEvents.THREAD.equals(item.kind())
                || !IntegrationKind.SLACK.name().equals(item.sourceTool())
                || !reference.id().equals(thread.toString())
                || !reference.kind().equals(item.kind().value())
                || !"AVAILABLE".equals(reference.availability())
                || !reference.origin().equals(origin(connection))) return Optional.empty();
        var team = teams.findUse(item.workspaceId(), connection).allowed().orElse(null);
        if (team == null || team.teamId().isBlank()) return Optional.empty();
        var proof = readers.checkBatch(item.workspaceId(), accountId, List.of(thread))
                .orElse(null);
        var checked = proof == null ? null : proof.recheck().get(thread);
        if (proof == null || checked == null) return Optional.empty();
        var window = new Window(
                accountId,
                List.of(checked.thread().getSlackChannelId()),
                ceiling(Instant.EPOCH),
                ceiling(clock.instant().plusNanos(1)),
                false,
                false,
                List.<Long>of());
        var entry = admitted(team, window, Map.of(thread, item.itemId()), page.offset(), page.limit(), proof)
                .get(thread);
        if (entry == null || !entry.item().equals(item)) return Optional.empty();
        int total = entry.counts().values().stream().mapToInt(Integer::intValue).sum();
        return Optional.of(new HistoryPage(
                entry.occurrences(), total > page.offset() + entry.occurrences().size()));
    }

    private Map<Long, Entry> admitted(
            MessageTeam team,
            Window window,
            Map<Long, Long> batch,
            int offset,
            int maximum,
            ChannelReaders.Batch proof) {
        long ws = team.workspaceId();
        long connection = team.connection().connectionId();
        return Objects.requireNonNull(transactions.execute(status -> {
            var checked = proof.recheck();
            var ids = batch.entrySet().stream()
                    .filter(row -> checked.containsKey(row.getKey()))
                    .map(Map.Entry::getValue)
                    .toList();
            var result = new HashMap<Long, Entry>();
            if (ids.isEmpty()) return result;
            var turns = rows.turns(ws, connection, team.teamId(), window, ids, offset, maximum).stream()
                    .collect(Collectors.groupingBy(Turn::getThreadId));
            var visible = threads.whole(ws, connection, team.teamId(), batch.keySet());
            var current = proof.recheck();
            for (long thread : visible) {
                var grant = current.get(thread);
                var messages = turns.get(thread);
                if (grant == null
                        || !team.equals(grant.team())
                        || messages == null
                        || !Objects.equals(
                                batch.get(thread), messages.getFirst().getItemId())
                        || !grant.thread()
                                .getSlackThreadTs()
                                .equals(messages.getFirst().getRoot())) continue;
                result.put(
                        thread,
                        entry(
                                ws,
                                connection,
                                messages,
                                window.daily(),
                                team,
                                grant.thread().getSlackChannelId()));
            }
            return result;
        }));
    }

    private static Entry entry(
            long ws, long connection, List<Turn> turns, boolean daily, MessageTeam team, String channel) {
        var first = turns.getFirst();
        var item = new ItemRef(ws, first.getItemId(), ThreadEvents.THREAD, connection);
        var origin = origin(connection);
        var events = turns.stream()
                .map(turn -> new SourceOccurrenceDTO(
                        turn.getStamp().equals(turn.getRoot()) ? "CREATED" : "REPLIED",
                        Objects.requireNonNull(SlackTs.toInstant(turn.getStamp())),
                        person(origin, turn.getActor(), turn.getActorName()),
                        null,
                        null,
                        null,
                        null,
                        null,
                        SlackLinks.message(team, channel, turn.getRoot(), turn.getStamp())))
                .toList();
        var counts = new HashMap<String, Integer>();
        int replies = first.getTotal() - first.getOpenings();
        if (first.getOpenings() > 0) counts.put("CREATED", first.getOpenings());
        if (replies > 0) counts.put("REPLIED", replies);
        var days = new HashMap<Day, Integer>();
        if (daily) {
            for (int i = 0; i < events.size(); i++)
                days.put(Day.of(events.get(i)), turns.get(i).getDayCount());
        }
        // The selected turns prove the participants only if none were omitted.
        var participants =
                !daily && first.getTotal() == events.size() && events.stream().noneMatch(event -> event.actor() == null)
                        ? events.stream()
                                .map(event -> Objects.requireNonNull(event.actor()))
                                .distinct()
                                .toList()
                        : null;
        return new Entry(
                item,
                person(origin, first.getAuthor(), first.getAuthorName()),
                events,
                Map.copyOf(counts),
                null,
                Map.copyOf(days),
                daily ? null : new Facts(replies, participants, null, null));
    }

    private static ProviderReference.Origin origin(long connection) {
        return ProviderReference.Origin.connection(connection, IntegrationKind.SLACK, "https://slack.com");
    }

    /** A person whose name this reader does not get has no reference: a bare member ID says nothing outside Slack. */
    private static ProviderReference.@Nullable Visible person(
            ProviderReference.Origin origin, @Nullable String subject, @Nullable String name) {
        return subject != null && name != null && subject.matches("[A-Z0-9]{1,64}")
                ? origin.person(subject, null, name, null)
                : null;
    }
}
